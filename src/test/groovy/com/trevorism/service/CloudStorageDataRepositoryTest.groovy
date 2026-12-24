package com.trevorism.service

import com.google.cloud.NoCredentials
import com.google.cloud.storage.Blob
import com.google.cloud.storage.BlobId
import com.google.cloud.storage.BlobInfo
import com.google.cloud.storage.Bucket
import com.google.cloud.storage.Storage
import com.google.cloud.storage.StorageException
import com.google.cloud.storage.StorageOptions
import com.trevorism.bean.StorageProvider
import com.trevorism.model.exception.ConflictException
import com.google.gson.Gson
import org.junit.jupiter.api.Test

import static org.junit.jupiter.api.Assertions.assertThrows

class CloudStorageDataRepositoryTest {

    private static final String BUCKET_NAME = "memory-trevorism"
    private static final long METADATA_GENERATION = 7L
    private static final Gson GSON = new Gson()
    private static final String LATEST_CONTENT = '[{"id":"1","name":"latest"}]'

    private static final StorageProvider MISSING_BUCKET = new StorageProvider() {
        @Override
        Bucket getBucket() {
            return null
        }

        @Override
        Storage getStorage() {
            return [get: { Object[] args -> null }] as Storage
        }
    }

    @Test
    void testTypesAreEmptyBeforeTheTenantBucketExists() {
        assert [] == new CloudStorageDataRepository(MISSING_BUCKET).getTypes()
    }

    @Test
    void testReadAllIsEmptyBeforeTheTenantBucketExists() {
        assert [] == new CloudStorageDataRepository(MISSING_BUCKET).readAll("task")
    }

    @Test
    void testReadIsEmptyBeforeTheTenantBucketExists() {
        assert [:] == new CloudStorageDataRepository(MISSING_BUCKET).read("task", "123")
    }

    @Test
    void testDeleteIsEmptyBeforeTheTenantBucketExists() {
        assert [:] == new CloudStorageDataRepository(MISSING_BUCKET).delete("task", "123")
    }

    @Test
    void testUpdateIsEmptyBeforeTheTenantBucketExists() {
        assert [:] == new CloudStorageDataRepository(MISSING_BUCKET).update("task", "123", [name: "first"])
    }

    @Test
    void testReadAllReturnsTheLatestContentRatherThanTheGenerationItsMetadataNamed() {
        FakeStorage fake = new FakeStorage()

        assert [[id: "1", name: "latest"]] == new CloudStorageDataRepository(fake.provider()).readAll("task")
        assert fake.contentReads == [BlobId.of(BUCKET_NAME, "task")]
    }

    @Test
    void testUpdateWritesOnlyIfTheGenerationItsMetadataNamedIsStillCurrent() {
        FakeStorage fake = new FakeStorage()

        new CloudStorageDataRepository(fake.provider()).update("task", "1", [name: "updated"])

        assert fake.writeOptions == [Storage.BlobTargetOption.generationMatch(METADATA_GENERATION)]
    }

    @Test
    void testWritingOntoAnExistingTypeSkipsTheBucketLookup() {
        FakeStorage fake = new FakeStorage()

        new CloudStorageDataRepository(fake.provider()).create("task", [id: "2", name: "second"])

        assert fake.bucketLookups == 0
        assert fake.writeOptions == [Storage.BlobTargetOption.generationMatch(METADATA_GENERATION)]
    }

    @Test
    void testWritingANewTypeEnsuresTheBucketAndRequiresTheTypeToStillBeAbsent() {
        FakeStorage fake = new FakeStorage(existingTypes: [])

        new CloudStorageDataRepository(fake.provider()).create("task", [id: "1", name: "first"])

        assert fake.bucketLookups == 1
        assert fake.writeOptions == [Storage.BlobTargetOption.doesNotExist()]
    }

    @Test
    void testUpdateReappliesItselfToTheLatestContentWhenAnotherWriteLandsFirst() {
        ContendedStorage contended = new ContendedStorage(concurrentWrites: 1)

        def updated = new CloudStorageDataRepository(contended.provider()).update("task", "existing", [name: "second"])

        assert updated == [name: "second", id: "existing"]
        assert contended.items() == [[id: "concurrent", name: "other"], [name: "second", id: "existing"]]
        assert contended.writeAttempts == 2
    }

    @Test
    void testCreateReappliesItselfToTheLatestContentWhenAnotherWriteLandsFirst() {
        ContendedStorage contended = new ContendedStorage(concurrentWrites: 2)

        new CloudStorageDataRepository(contended.provider()).create("task", [id: "new", name: "third"])

        assert contended.items()*.id == ["existing", "concurrent", "concurrent", "new"]
        assert contended.writeAttempts == 3
    }

    @Test
    void testDeleteReappliesItselfToTheLatestContentWhenAnotherWriteLandsFirst() {
        ContendedStorage contended = new ContendedStorage(concurrentWrites: 1)

        new CloudStorageDataRepository(contended.provider()).delete("task", "existing")

        assert contended.items() == [[id: "concurrent", name: "other"]]
    }

    @Test
    void testAWriteThatKeepsLosingToConcurrentWritesIsAConflict() {
        ContendedStorage contended = new ContendedStorage(concurrentWrites: Integer.MAX_VALUE)

        assertThrows(ConflictException) {
            new CloudStorageDataRepository(contended.provider()).update("task", "existing", [name: "second"])
        }
        assert contended.writeAttempts == 5
    }

    @Test
    void testCreatingAnIdThatAlreadyExistsIsAConflictWithoutWriting() {
        ContendedStorage contended = new ContendedStorage()

        assertThrows(ConflictException) {
            new CloudStorageDataRepository(contended.provider()).create("task", [id: "existing", name: "again"])
        }
        assert contended.writeAttempts == 0
    }

    private static class ContendedStorage {
        int concurrentWrites
        int writeAttempts
        long generation = 1L
        String content = '[{"id":"existing","name":"first"}]'

        Storage storage = [
                getOptions  : { -> StorageOptions.newBuilder().setProjectId("test").setCredentials(NoCredentials.getInstance()).build() },
                get         : { BlobId blobId, Object[] options -> BlobInfo.newBuilder(BlobId.of(blobId.bucket, blobId.name, generation)).build().asBlob(storage) },
                readAllBytes: { BlobId blobId, Object[] options -> content.getBytes("UTF-8") },
                create      : { BlobInfo blobInfo, byte[] written, Storage.BlobTargetOption[] options ->
                    writeAttempts++
                    if (concurrentWrites > 0) {
                        concurrentWrites--
                        commit(GSON.toJson(items() + [[id: "concurrent", name: "other"]]))
                    }
                    if (!(Storage.BlobTargetOption.generationMatch(generation) in options)) {
                        throw new StorageException(412, "Precondition Failed")
                    }
                    commit(new String(written, "UTF-8"))
                    null
                }
        ] as Storage

        private void commit(String newContent) {
            content = newContent
            generation++
        }

        List<Map<String, Object>> items() {
            return GSON.fromJson(content, List) as List<Map<String, Object>>
        }

        StorageProvider provider() {
            Storage fakeStorage = storage
            return new StorageProvider() {
                @Override
                Storage getStorage() {
                    return fakeStorage
                }

                @Override
                Bucket getOrCreateBucket() {
                    return null
                }
            }
        }
    }

    private static class FakeStorage {
        List<BlobId> contentReads = []
        List<Storage.BlobTargetOption> writeOptions = []
        int bucketLookups
        List<String> existingTypes = ["task"]

        Storage storage = [
                getOptions  : { -> StorageOptions.newBuilder().setProjectId("test").setCredentials(NoCredentials.getInstance()).build() },
                get         : { BlobId blobId, Object[] options -> blobId.name in existingTypes ? blobAt(blobId) : null },
                readAllBytes: { BlobId blobId, Object[] options ->
                    contentReads << blobId
                    LATEST_CONTENT.getBytes("UTF-8")
                },
                create      : { BlobInfo blobInfo, byte[] content, Storage.BlobTargetOption[] options ->
                    writeOptions.addAll(options)
                    null
                }
        ] as Storage

        private Blob blobAt(BlobId blobId) {
            return BlobInfo.newBuilder(BlobId.of(blobId.bucket, blobId.name, METADATA_GENERATION)).build().asBlob(storage)
        }

        StorageProvider provider() {
            Storage fakeStorage = storage
            return new StorageProvider() {
                @Override
                Storage getStorage() {
                    return fakeStorage
                }

                @Override
                Bucket getOrCreateBucket() {
                    bucketLookups++
                    return null
                }
            }
        }
    }
}

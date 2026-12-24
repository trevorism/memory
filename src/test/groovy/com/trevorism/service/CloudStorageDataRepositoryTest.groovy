package com.trevorism.service

import com.google.cloud.NoCredentials
import com.google.cloud.storage.Blob
import com.google.cloud.storage.BlobId
import com.google.cloud.storage.BlobInfo
import com.google.cloud.storage.Bucket
import com.google.cloud.storage.Storage
import com.google.cloud.storage.StorageOptions
import com.trevorism.bean.StorageProvider
import org.junit.jupiter.api.Test

class CloudStorageDataRepositoryTest {

    private static final String BUCKET_NAME = "memory-trevorism"
    private static final long METADATA_GENERATION = 7L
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

        assert fake.writeOptions == [Storage.BlobWriteOption.generationMatch(METADATA_GENERATION)]
    }

    private static class FakeStorage {
        List<BlobId> contentReads = []
        List<Storage.BlobWriteOption> writeOptions = []

        Storage storage = [
                getOptions  : { -> StorageOptions.newBuilder().setProjectId("test").setCredentials(NoCredentials.getInstance()).build() },
                get         : { BlobId blobId, Object[] options -> blobAt(blobId) },
                readAllBytes: { BlobId blobId, Object[] options ->
                    contentReads << blobId
                    LATEST_CONTENT.getBytes("UTF-8")
                },
                createFrom  : { BlobInfo blobInfo, InputStream content, Storage.BlobWriteOption[] options ->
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
                    return null
                }
            }
        }
    }
}

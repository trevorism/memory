package com.trevorism.service

import com.google.cloud.storage.Blob
import com.google.cloud.storage.BlobId
import com.google.cloud.storage.BlobInfo
import com.google.cloud.storage.Bucket
import com.google.cloud.storage.Storage
import com.google.cloud.storage.StorageException
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.trevorism.bean.StorageProvider
import com.trevorism.model.exception.ConflictException

import groovy.transform.TypeChecked
import java.util.concurrent.ThreadLocalRandom

@TypeChecked
@jakarta.inject.Singleton
class CloudStorageDataRepository implements DataRepository {

    private static final int PRECONDITION_FAILED = 412
    private static final int WRITE_ATTEMPTS = 5
    private static final long BACKOFF_STEP_MILLIS = 25
    private final StorageProvider storageProvider
    private Gson gson = new GsonBuilder().setDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'").create()

    CloudStorageDataRepository(StorageProvider storageProvider) {
        this.storageProvider = storageProvider
    }

    @Override
    List<String> getTypes() {
        Bucket bucket = storageProvider.bucket
        if (!bucket) {
            return []
        }
        List<String> fileNames = []
        bucket.list().iterateAll().each { Blob blob ->
            if(!blob.getName().endsWith("/")) {
                fileNames.add(blob.getName())
            }
        }
        return fileNames
    }

    @Override
    Map<String, Object> create(String kind, Map<String, Object> data) {
        kind = kind.toLowerCase()
        addIdIfItDoesNotExist(data)
        return writeAgainstLatest(kind) { Blob blob ->
            List<Map<String, Object>> items = parseBlob(blob)
            if (items.find { it.id == data.id }) {
                throw new ConflictException("Item with id ${data.id} already exists in ${kind}")
            }
            items << data
            writeFullFile(kind, items, blob)
            return data
        }
    }

    @Override
    int bulkReplace(String kind, List<Map<String, Object>> data) {
        kind = kind.toLowerCase()
        data.each { addIdIfItDoesNotExist(it) }
        return writeAgainstLatest(kind) { Blob blob ->
            writeFullFile(kind, data, blob)
            return data.size()
        }
    }

    @Override
    Map<String, Object> read(String kind, String id) {
        kind = kind.toLowerCase()
        def item = readAll(kind).find { it.id == id }
        if (!item) {
            return [:]
        }
        return item
    }

    @Override
    List<Map<String, Object>> readAll(String kind) {
        return parseBlob(readBlob(kind.toLowerCase()))
    }

    @Override
    Map<String, Object> update(String kind, String id, Map<String, Object> data) {
        kind = kind.toLowerCase()
        return writeAgainstLatest(kind) { Blob blob ->
            List<Map<String, Object>> items = parseBlob(blob)
            def existing = items.find { it.id == id }
            if (!existing) {
                return [:] as Map<String, Object>
            }
            data["id"] = id
            items.remove(existing)
            items << data
            writeFullFile(kind, items, blob)
            return data
        }
    }

    @Override
    Map<String, Object> delete(String kind, String id) {
        kind = kind.toLowerCase()
        return writeAgainstLatest(kind) { Blob blob ->
            List<Map<String, Object>> items = parseBlob(blob)
            def existing = items.find { it.id == id }
            if (!existing) {
                return [:] as Map<String, Object>
            }
            items.remove(existing)
            writeFullFile(kind, items, blob)
            return existing
        }
    }

    private <T> T writeAgainstLatest(String kind, Closure<T> write) {
        StaleGenerationException lastConflict = null
        for (int attempt = 1; attempt <= WRITE_ATTEMPTS; attempt++) {
            try {
                return write(readBlob(kind))
            } catch (StaleGenerationException e) {
                lastConflict = e
                if (attempt < WRITE_ATTEMPTS) {
                    Thread.sleep(ThreadLocalRandom.current().nextLong(1, BACKOFF_STEP_MILLIS * attempt + 1))
                }
            }
        }
        throw new ConflictException("${kind} was modified concurrently, the write was not applied", lastConflict)
    }

    private Blob readBlob(String kind) {
        return storageProvider.storage.get(BlobId.of(storageProvider.bucketName, kind))
    }

    private List<Map<String, Object>> parseBlob(Blob blob) {
        if (blob == null) {
            return []
        }
        byte[] latestContent = storageProvider.storage.readAllBytes(BlobId.of(blob.bucket, blob.name))
        return gson.fromJson(new String(latestContent, "UTF-8"), List) ?: []
    }

    private void writeFullFile(String kind, List<Map<String, Object>> items, Blob latest) {
        if (latest == null) {
            storageProvider.getOrCreateBucket()
        }
        BlobInfo blobInfo = BlobInfo.newBuilder(BlobId.of(storageProvider.bucketName, kind)).build()
        byte[] content = gson.toJson(items).getBytes("UTF-8")
        try {
            storageProvider.storage.create(blobInfo, content, preconditionFor(latest))
        } catch (StorageException e) {
            if (e.code == PRECONDITION_FAILED) {
                throw new StaleGenerationException(e)
            }
            throw e
        }
    }

    private static class StaleGenerationException extends RuntimeException {
        StaleGenerationException(StorageException cause) {
            super(cause)
        }
    }

    private static Storage.BlobTargetOption preconditionFor(Blob blob) {
        if (blob == null) {
            return Storage.BlobTargetOption.doesNotExist()
        }
        return Storage.BlobTargetOption.generationMatch(blob.getGeneration())
    }

    private static void addIdIfItDoesNotExist(Map<String, Object> jsonObject) {
        if (!jsonObject["id"])
            jsonObject["id"] = UUID.randomUUID().toString()

    }
}

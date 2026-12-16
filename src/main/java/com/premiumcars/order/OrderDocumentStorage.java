package com.premiumcars.order;

import java.util.UUID;

/** Where the bytes of the orders' documents are kept: private, never reachable by a public URL. */
public interface OrderDocumentStorage {

    /** A stored file read back; {@code contentType} is what it was stored with. */
    record StoredFile(byte[] bytes, String contentType) {
    }

    /** @return the storage key, "orders/{orderId}/{uuid}.{ext}" */
    default String put(long orderId, byte[] bytes, String contentType) {
        return putIn("orders/" + orderId, bytes, contentType);
    }

    /**
     * Stores a file under a fixed folder of the caller's (e.g. "finance/12"; lower-case letters, digits, "-" and "/").
     *
     * @return the storage key, "{folder}/{uuid}.{ext}"
     */
    String putIn(String folder, byte[] bytes, String contentType);

    /** The key of a new file in {@code folder}; refuses a folder that could leave the storage's root. */
    static String newKey(String folder, String contentType) {
        if (folder == null || !folder.matches("[a-z0-9-]+(/[a-z0-9-]+)*")) {
            throw new IllegalArgumentException("Bad storage folder: " + folder);
        }
        return folder + "/" + UUID.randomUUID() + "." + DocumentFileType.extensionOf(contentType);
    }

    /** @throws java.io.UncheckedIOException when the file cannot be read */
    StoredFile get(String storageKey);

    /** Removes the stored file; nothing happens for a key that is not there. */
    void delete(String storageKey);
}

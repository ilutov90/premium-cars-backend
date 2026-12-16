package com.premiumcars.finance;

import java.io.UncheckedIOException;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.premiumcars.common.BadRequestException;
import com.premiumcars.common.NotFoundException;
import com.premiumcars.finance.FinanceDtos.EntryFile;
import com.premiumcars.finance.FinanceEntryFileRepository.StoredEntryFile;
import com.premiumcars.order.DocumentFileType;
import com.premiumcars.order.OrderDocumentService;
import com.premiumcars.order.OrderDocumentStorage;
import com.premiumcars.order.OrderDocumentStorage.StoredFile;

/**
 * The files of the finance entries (invoices, receipts): PDF, DOC, DOCX, JPEG, PNG, WEBP recognised by their bytes,
 * kept in the orders' private document storage under "finance/{entryId}/". Not transactional: the file is stored
 * first (a network call), then the row is inserted; a failed insert removes the file again.
 */
@Service
public class FinanceFileService {

    private static final Logger log = LoggerFactory.getLogger(FinanceFileService.class);
    public static final int MAX_FILE_BYTES = OrderDocumentService.MAX_FILE_BYTES;

    /** A stored file ready to be sent back. */
    public record FileContent(String fileName, String contentType, byte[] bytes) {
    }

    private final FinanceEntryRepository entries;
    private final FinanceEntryFileRepository files;
    private final OrderDocumentStorage storage;

    public FinanceFileService(FinanceEntryRepository entries, FinanceEntryFileRepository files,
                              OrderDocumentStorage storage) {
        this.entries = entries;
        this.files = files;
        this.storage = storage;
    }

    public EntryFile upload(long entryId, String uploadedName, byte[] bytes, String admin) {
        requireEntry(entryId);
        if (bytes == null || bytes.length == 0) {
            throw new BadRequestException("Choose a file");
        }
        if (bytes.length > MAX_FILE_BYTES) {
            throw new BadRequestException("The file is larger than 25 MB");
        }
        DocumentFileType type = DocumentFileType.detect(bytes, uploadedName).orElseThrow(() ->
                new BadRequestException("The file is not supported: PDF, DOC, DOCX, JPEG, PNG or WEBP only"));
        String name = OrderDocumentService.fileName(uploadedName, type);
        if (name == null) {
            name = "file-" + entryId + "." + type.extension();
        }
        String key = storage.putIn("finance/" + entryId, bytes, type.contentType());
        try {
            long id = files.insert(entryId, name, type.contentType(), bytes.length, key, admin);
            return files.find(entryId, id).orElseThrow().view();
        } catch (RuntimeException e) {
            removeQuietly(key);
            throw e;
        }
    }

    public FileContent file(long entryId, long fileId) {
        StoredEntryFile f = find(entryId, fileId);
        try {
            StoredFile stored = storage.get(f.storageKey());
            return new FileContent(f.fileName(), f.contentType() != null ? f.contentType() : stored.contentType(),
                    stored.bytes());
        } catch (UncheckedIOException e) {
            log.warn("File {} of finance entry {} is not readable: {}", fileId, entryId, e.toString());
            throw new NotFoundException("The file " + fileId + " is not available");
        }
    }

    public void deleteFile(long entryId, long fileId) {
        StoredEntryFile f = find(entryId, fileId);
        files.delete(entryId, fileId);
        removeQuietly(f.storageKey());
    }

    /** Deletes the entry with its files (the rows go with the entry, then the stored bytes). */
    public void deleteEntry(long entryId) {
        requireEntry(entryId);
        List<StoredEntryFile> stored = files.findByEntry(entryId);
        entries.delete(entryId);
        stored.forEach(f -> removeQuietly(f.storageKey()));
    }

    private void requireEntry(long entryId) {
        if (entries.findById(entryId).isEmpty()) {
            throw new NotFoundException("Entry not found: " + entryId);
        }
    }

    private StoredEntryFile find(long entryId, long fileId) {
        return files.find(entryId, fileId).orElseThrow(() -> new NotFoundException("File not found: " + fileId));
    }

    private void removeQuietly(String key) {
        try {
            storage.delete(key);
        } catch (RuntimeException e) {
            log.warn("Could not delete the stored file {}: {}", key, e.toString());
        }
    }
}

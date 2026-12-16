package com.premiumcars.finance;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.premiumcars.finance.FinanceDtos.EntryFile;

/** All SQL for the {@code finance_entry_file} table. */
@Repository
public class FinanceEntryFileRepository {

    /** A file with where its bytes are kept. */
    record StoredEntryFile(long id, long entryId, String fileName, String contentType, long size,
                           String storageKey) {

        EntryFile view() {
            return new EntryFile(id, fileName, contentType, size);
        }
    }

    private static final String SELECT =
            "SELECT id, entry_id, file_name, content_type, size_bytes, storage_key FROM finance_entry_file ";

    private final JdbcClient jdbc;

    public FinanceEntryFileRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static StoredEntryFile map(ResultSet rs, int n) throws SQLException {
        return new StoredEntryFile(rs.getLong("id"), rs.getLong("entry_id"), rs.getString("file_name"),
                rs.getString("content_type"), rs.getLong("size_bytes"), rs.getString("storage_key"));
    }

    public List<StoredEntryFile> findByEntry(long entryId) {
        return jdbc.sql(SELECT + "WHERE entry_id = :entryId ORDER BY id")
                .param("entryId", entryId)
                .query(FinanceEntryFileRepository::map)
                .list();
    }

    /** The files of these entries, oldest first per entry. */
    public Map<Long, List<EntryFile>> viewsByEntry(Collection<Long> entryIds) {
        Map<Long, List<EntryFile>> byEntry = new HashMap<>();
        if (entryIds.isEmpty()) {
            return byEntry;
        }
        jdbc.sql(SELECT + "WHERE entry_id IN (:ids) ORDER BY entry_id, id")
                .param("ids", entryIds)
                .query(FinanceEntryFileRepository::map)
                .list()
                .forEach(f -> byEntry.computeIfAbsent(f.entryId(), k -> new ArrayList<>()).add(f.view()));
        return byEntry;
    }

    public Optional<StoredEntryFile> find(long entryId, long fileId) {
        return jdbc.sql(SELECT + "WHERE entry_id = :entryId AND id = :id")
                .param("entryId", entryId)
                .param("id", fileId)
                .query(FinanceEntryFileRepository::map)
                .optional();
    }

    public long insert(long entryId, String fileName, String contentType, long size, String storageKey,
                       String admin) {
        Map<String, Object> p = new HashMap<>();
        p.put("entryId", entryId);
        p.put("fileName", fileName);
        p.put("contentType", contentType);
        p.put("size", size);
        p.put("key", storageKey);
        p.put("admin", admin);
        return jdbc.sql("""
                        INSERT INTO finance_entry_file (entry_id, file_name, content_type, size_bytes, storage_key,
                                                        uploaded_by)
                        VALUES (:entryId, :fileName, :contentType, :size, :key, :admin)
                        RETURNING id""")
                .params(p)
                .query(Long.class)
                .single();
    }

    public boolean delete(long entryId, long fileId) {
        return jdbc.sql("DELETE FROM finance_entry_file WHERE entry_id = :entryId AND id = :id")
                .param("entryId", entryId)
                .param("id", fileId)
                .update() == 1;
    }
}

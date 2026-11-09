package dev.testweaver.library;

import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class LibraryService {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final BookCatalogClient catalog;
    private final String defect;

    LibraryService(JdbcTemplate db, TransactionTemplate tx, BookCatalogClient catalog,
                   @Value("${library.defect}") String defect) {
        this.db = db;
        this.tx = tx;
        this.catalog = catalog;
        this.defect = defect;
        if (!Set.of("none", "missing-stock-update").contains(defect)) throw new IllegalArgumentException("Unknown defect");
    }

    Map<String,Object> member(UUID run, String name) {
        if (name == null || name.isBlank() || name.length() > 100) throw new LibraryError(400, "INVALID_MEMBER_NAME");
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO members(id,run_id,name) VALUES (?,?,?)", id, run, name);
        return Map.of("id", id, "name", name);
    }

    Map<String,Object> importBook(UUID run, String isbn) {
        if (isbn == null || !isbn.matches("[0-9]{13}")) throw new LibraryError(400, "INVALID_ISBN");
        var existing = db.queryForList("SELECT id,run_id FROM books WHERE isbn=?", isbn);
        if (!existing.isEmpty()) {
            if (!run.equals(existing.getFirst().get("run_id"))) throw new LibraryError(409, "ISBN_USED_BY_ANOTHER_RUN");
            return book(run, (UUID) existing.getFirst().get("id"));
        }
        var metadata = catalog.find(isbn);
        return tx.execute(status -> {
            db.update("INSERT INTO books(id,run_id,isbn,vendor_id,title) VALUES (?,?,?,?,?) ON CONFLICT (isbn) DO NOTHING",
                    UUID.randomUUID(), run, isbn, metadata.vendorId(), metadata.title());
            var stored = db.queryForMap("SELECT id,run_id FROM books WHERE isbn=?", isbn);
            if (!run.equals(stored.get("run_id"))) throw new LibraryError(409, "ISBN_USED_BY_ANOTHER_RUN");
            return book(run, (UUID) stored.get("id"));
        });
    }

    Map<String,Object> book(UUID run, UUID id) {
        return one("SELECT id,isbn,vendor_id AS \"vendorId\",title,total_copies AS \"totalCopies\",available_copies AS \"availableCopies\" FROM books WHERE id=? AND run_id=?", id, run);
    }

    Map<String,Object> loan(UUID run, UUID id) {
        return one("SELECT id,member_id AS \"memberId\",book_id AS \"bookId\",status FROM loans WHERE id=? AND run_id=?", id, run);
    }

    Map<String,Object> borrow(UUID run, UUID member, UUID book, String key) {
        if (member == null || book == null || key == null || !key.matches("[A-Za-z0-9_-]{1,100}"))
            throw new LibraryError(400, "INVALID_BORROW_REQUEST");
        return tx.execute(status -> {
            db.queryForList("SELECT pg_advisory_xact_lock(hashtext(?))", run + ":" + key);
            var existing = db.queryForList("SELECT id,member_id,book_id FROM loans WHERE run_id=? AND idempotency_key=?", run, key);
            if (!existing.isEmpty()) {
                var row = existing.getFirst();
                if (!member.equals(row.get("member_id")) || !book.equals(row.get("book_id")))
                    throw new LibraryError(409, "IDEMPOTENCY_CONFLICT");
                return loan(run, (UUID) row.get("id"));
            }
            one("SELECT id FROM members WHERE id=? AND run_id=?", member, run);
            var stock = one("SELECT available_copies FROM books WHERE id=? AND run_id=? FOR UPDATE", book, run);
            if (((Number) stock.get("available_copies")).intValue() == 0) throw new LibraryError(409, "BOOK_UNAVAILABLE");
            if (!db.queryForList("SELECT id FROM loans WHERE member_id=? AND book_id=? AND status='ACTIVE'", member, book).isEmpty())
                throw new LibraryError(409, "ALREADY_BORROWED");
            UUID id = UUID.randomUUID();
            db.update("INSERT INTO loans(id,run_id,member_id,book_id,status,idempotency_key) VALUES (?,?,?,?,'ACTIVE',?)", id, run, member, book, key);
            if (!defect.equals("missing-stock-update"))
                db.update("UPDATE books SET available_copies=available_copies-1 WHERE id=?", book);
            return loan(run, id);
        });
    }

    Map<String,Object> returnLoan(UUID run, UUID id) {
        return tx.execute(status -> {
            UUID book = (UUID) one("SELECT book_id FROM loans WHERE id=? AND run_id=?", id, run).get("book_id");
            one("SELECT id FROM books WHERE id=? AND run_id=? FOR UPDATE", book, run);
            var current = one("SELECT status FROM loans WHERE id=? AND run_id=? FOR UPDATE", id, run);
            if (current.get("status").equals("ACTIVE")) {
                db.update("UPDATE loans SET status='RETURNED' WHERE id=?", id);
                db.update("UPDATE books SET available_copies=available_copies+1 WHERE id=?", book);
            }
            return loan(run, id);
        });
    }

    void cleanup(UUID run) {
        tx.executeWithoutResult(status -> {
            db.update("DELETE FROM loans WHERE run_id=?", run);
            db.update("DELETE FROM books WHERE run_id=?", run);
            db.update("DELETE FROM members WHERE run_id=?", run);
        });
    }

    private Map<String,Object> one(String sql, Object... args) {
        var rows = db.queryForList(sql, args);
        if (rows.isEmpty()) throw new LibraryError(404, "NOT_FOUND");
        return rows.getFirst();
    }
}

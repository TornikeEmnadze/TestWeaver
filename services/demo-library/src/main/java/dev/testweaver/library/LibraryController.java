package dev.testweaver.library;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
class LibraryController {
    record MemberRequest(String name) {}
    record ImportRequest(String isbn) {}
    record BorrowRequest(UUID memberId, UUID bookId) {}
    private final LibraryService library;
    private final byte[] token;

    LibraryController(LibraryService library, @Value("${library.fixture-token}") String token) {
        this.library = library;
        if (token.length() < 16) throw new IllegalArgumentException("Fixture token must have at least 16 characters");
        this.token = token.getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping("/members") @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    Map<String,Object> member(@RequestHeader("X-Test-Run-Id") UUID run, @RequestBody MemberRequest body) {
        return library.member(run, body.name());
    }
    @PostMapping("/books/import")
    Map<String,Object> importBook(@RequestHeader("X-Test-Run-Id") UUID run, @RequestBody ImportRequest body) {
        return library.importBook(run, body.isbn());
    }
    @GetMapping("/books/{id}")
    Map<String,Object> book(@RequestHeader("X-Test-Run-Id") UUID run, @PathVariable UUID id) { return library.book(run, id); }
    @PostMapping("/loans")
    Map<String,Object> borrow(@RequestHeader("X-Test-Run-Id") UUID run,
                             @RequestHeader("Idempotency-Key") String key, @RequestBody BorrowRequest body) {
        return library.borrow(run, body.memberId(), body.bookId(), key);
    }
    @GetMapping("/loans/{id}")
    Map<String,Object> loan(@RequestHeader("X-Test-Run-Id") UUID run, @PathVariable UUID id) { return library.loan(run, id); }
    @PostMapping("/loans/{id}/return")
    Map<String,Object> returnLoan(@RequestHeader("X-Test-Run-Id") UUID run, @PathVariable UUID id) { return library.returnLoan(run, id); }

    @DeleteMapping("/fixtures/{run}") @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    void cleanup(@PathVariable UUID run, @RequestHeader("X-Fixture-Token") String provided) {
        if (!MessageDigest.isEqual(token, provided.getBytes(StandardCharsets.UTF_8))) throw new LibraryError(403, "FORBIDDEN");
        library.cleanup(run);
    }

    @ExceptionHandler(LibraryError.class)
    ResponseEntity<?> error(LibraryError e) { return ResponseEntity.status(e.status).body(Map.of("code", e.code)); }
}

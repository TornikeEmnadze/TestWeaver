package dev.testweaver.library;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class BookCatalogClient {
    record Book(String vendorId, String title) {}

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(1)).followRedirects(HttpClient.Redirect.NEVER).build();
    private final URI base;
    private final Duration timeout;
    private final String userAgent;
    private final ObjectMapper mapper;
    private final Map<String, Book> cache = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Book> entry) { return size() > 100; }
    });

    BookCatalogClient(ObjectMapper mapper, @Value("${library.catalog-url}") String base,
                      @Value("${library.catalog-timeout-ms}") int timeoutMs,
                      @Value("${library.catalog-user-agent}") String userAgent) {
        this.mapper = mapper;
        this.base = URI.create(base);
        this.timeout = Duration.ofMillis(timeoutMs);
        this.userAgent = userAgent;
        if (!Set.of("http", "https").contains(this.base.getScheme()) || this.base.getHost() == null
                || this.base.getUserInfo() != null || timeoutMs < 100 || timeoutMs > 10000)
            throw new IllegalArgumentException("Invalid catalog configuration");
    }

    Book find(String isbn) {
        Book cached = cache.get(isbn);
        if (cached != null) return cached;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                URI uri = base.resolve("/isbn/" + isbn + ".json");
                HttpResponse<String> response = null;
                for (int redirects = 0; redirects <= 2; redirects++) {
                    response = client.send(HttpRequest.newBuilder(uri).timeout(timeout)
                            .header("User-Agent", userAgent).GET().build(), HttpResponse.BodyHandlers.ofString());
                    if (!Set.of(301, 302, 303, 307, 308).contains(response.statusCode())) break;
                    URI next = uri.resolve(response.headers().firstValue("location").orElseThrow());
                    if (!Objects.equals(next.getHost(), base.getHost()) || next.getPort() != base.getPort()
                            || !next.getScheme().equals(base.getScheme()) || next.getUserInfo() != null)
                        throw new LibraryError(502, "CATALOG_REDIRECT_REJECTED");
                    uri = next;
                }
                if (response.statusCode() == 404) throw new LibraryError(404, "CATALOG_BOOK_NOT_FOUND");
                if (response.statusCode() >= 500 && attempt == 0) continue;
                if (response.statusCode() != 200 || response.body().length() > 200000)
                    throw new LibraryError(502, "CATALOG_FAILURE");
                var body = mapper.readTree(response.body());
                String title = body.path("title").asText("");
                String id = body.path("key").asText("");
                if (title.isBlank() || title.length() > 500 || !id.matches("/books/[A-Za-z0-9]+") || id.length() > 100)
                    throw new LibraryError(502, "CATALOG_INVALID_RESPONSE");
                Book book = new Book(id, title);
                cache.put(isbn, book);
                return book;
            } catch (HttpTimeoutException e) {
                if (attempt == 1) throw new LibraryError(504, "CATALOG_TIMEOUT");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new LibraryError(502, "CATALOG_INTERRUPTED");
            } catch (LibraryError e) { throw e; }
            catch (Exception e) { throw new LibraryError(502, "CATALOG_INVALID_RESPONSE"); }
        }
        throw new LibraryError(504, "CATALOG_TIMEOUT");
    }
}

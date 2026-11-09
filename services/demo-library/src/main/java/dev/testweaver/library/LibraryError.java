package dev.testweaver.library;

class LibraryError extends RuntimeException {
    final int status;
    final String code;

    LibraryError(int status, String code) {
        super(code);
        this.status = status;
        this.code = code;
    }
}

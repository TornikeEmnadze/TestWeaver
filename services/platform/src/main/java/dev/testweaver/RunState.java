package dev.testweaver;

/** Contract states; PREPARING and COMPILING are reserved for future job transitions. */
public enum RunState {
    QUEUED, PREPARING, COMPILING, RUNNING, PASSED, FAILED, ERROR, CANCELLED, TIMED_OUT
}

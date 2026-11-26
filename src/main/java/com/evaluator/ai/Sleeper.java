package com.evaluator.ai;

/**
 * Waiting, behind an interface so tests can replace real sleeping with an instant fake.
 */
@FunctionalInterface
public interface Sleeper {

    void sleep(long millis) throws InterruptedException;

    /** The real one. */
    Sleeper SYSTEM = Thread::sleep;
}

package dev.fosse.civics.core.bank;

/**
 * Test inventory: a live diamond count, a capacity, and a "saved" snapshot standing for the player data file.
 * {@link #save()} copies live to saved; {@link #crash()} throws the live state away and reloads the saved one.
 * {@link #failAfter} makes the n-th port call (counted from 1) and every later one throw {@link SimulatedCrash}.
 */
public final class FakeInventory implements InventoryPort {
    /** The server process died at this point; nothing after it ran. An Error, so no bank code can catch it. */
    public static final class SimulatedCrash extends Error {
        SimulatedCrash(int call) {
            super("simulated crash at port call " + call);
        }
    }

    private int live;
    private int saved;
    private int capacity = 36 * 64;
    private int calls;
    private int failAt = Integer.MAX_VALUE;
    private boolean afterEffect;
    private int failOnceAt;

    /** Sets both the live and the saved count, as if the player logged in holding n diamonds. */
    public void set(int n) {
        live = n;
        saved = n;
    }

    /** Most diamonds the inventory can hold. */
    public void capacity(int n) {
        capacity = n;
    }

    /** Overwrites the saved count only (a tampered or unexpected player file). */
    public void setSaved(int n) {
        saved = n;
    }

    public int saved() {
        return saved;
    }

    public int calls() {
        return calls;
    }

    /** Counting from the next call, the n-th call and every later one throw before doing anything. */
    public void failAfter(int n) {
        failAfter(n, false);
    }

    /** As {@link #failAfter(int)}; with {@code afterEffect} the n-th call does its work first, then throws. */
    public void failAfter(int n, boolean afterEffect) {
        this.calls = 0; // count from the next call
        this.failAt = n;
        this.afterEffect = afterEffect;
    }

    /**
     * Counting from the next call, the n-th call throws an IllegalStateException before doing anything, once: an
     * in-process failure (the server keeps running and later calls work).
     */
    public void failOnce(int n) {
        this.calls = 0;
        this.failOnceAt = n;
    }

    /** The server restarts: the live inventory is what was saved, and faults are disarmed. */
    public void crash() {
        live = saved;
        failAt = Integer.MAX_VALUE;
        failOnceAt = 0;
        calls = 0;
    }

    @Override public int plainDiamonds() {
        before();
        int n = live;
        after();
        return n;
    }

    @Override public int roomForDiamonds() {
        before();
        int n = capacity - live;
        after();
        return n;
    }

    @Override public void removeDiamonds(int n) {
        before();
        if (n > live) {
            throw new IllegalStateException("only " + live + " diamonds present");
        }
        live -= n;
        after();
    }

    @Override public void addDiamonds(int n) {
        before();
        if (n > capacity - live) {
            throw new IllegalStateException("no room for " + n + " diamonds");
        }
        live += n;
        after();
    }

    @Override public void save() {
        before();
        saved = live;
        after();
    }

    private void before() {
        calls++;
        if (calls == failOnceAt) {
            failOnceAt = 0;
            throw new IllegalStateException("simulated port failure at call " + calls);
        }
        if (calls >= failAt && !(afterEffect && calls == failAt)) {
            throw new SimulatedCrash(calls);
        }
    }

    private void after() {
        if (afterEffect && calls == failAt) {
            throw new SimulatedCrash(calls);
        }
    }
}

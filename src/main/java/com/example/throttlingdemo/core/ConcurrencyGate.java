package com.example.throttlingdemo.core;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Resizable concurrency gate. It limits in-flight work rather than request
 * rate, which is often the resource that saturates first at fan-out points.
 * The capacity can be changed at runtime.
 */
public final class ConcurrencyGate {

    private final ReentrantLock lock = new ReentrantLock(true);
    private final Condition capacityAvailable = lock.newCondition();

    private int capacity;
    private int inUse;

    public ConcurrencyGate(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be at least 1");
        }
        this.capacity = capacity;
    }

    public boolean tryAcquire() {
        lock.lock();
        try {
            if (inUse < capacity) {
                inUse++;
                return true;
            }
            return false;
        } finally {
            lock.unlock();
        }
    }

    public boolean tryAcquire(long timeoutMillis) throws InterruptedException {
        long remainingNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(0, timeoutMillis));
        lock.lockInterruptibly();
        try {
            while (inUse >= capacity) {
                if (remainingNanos <= 0) {
                    return false;
                }
                remainingNanos = capacityAvailable.awaitNanos(remainingNanos);
            }
            inUse++;
            return true;
        } finally {
            lock.unlock();
        }
    }

    public void acquire() throws InterruptedException {
        lock.lockInterruptibly();
        try {
            while (inUse >= capacity) {
                capacityAvailable.await();
            }
            inUse++;
        } finally {
            lock.unlock();
        }
    }

    public void release() {
        lock.lock();
        try {
            if (inUse > 0) {
                inUse--;
            }
            capacityAvailable.signal();
        } finally {
            lock.unlock();
        }
    }

    public void setCapacity(int newCapacity) {
        if (newCapacity < 1) {
            throw new IllegalArgumentException("capacity must be at least 1");
        }
        lock.lock();
        try {
            capacity = newCapacity;
            capacityAvailable.signalAll();
        } finally {
            lock.unlock();
        }
    }

    public int inUse() {
        lock.lock();
        try {
            return inUse;
        } finally {
            lock.unlock();
        }
    }

    public int capacity() {
        lock.lock();
        try {
            return capacity;
        } finally {
            lock.unlock();
        }
    }

    public int available() {
        lock.lock();
        try {
            return Math.max(0, capacity - inUse);
        } finally {
            lock.unlock();
        }
    }

    public double utilizationPercent() {
        lock.lock();
        try {
            return Math.min(100.0, inUse * 100.0 / capacity);
        } finally {
            lock.unlock();
        }
    }
}

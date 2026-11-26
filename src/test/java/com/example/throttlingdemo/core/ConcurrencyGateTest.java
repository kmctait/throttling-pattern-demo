package com.example.throttlingdemo.core;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ConcurrencyGateTest {

    @Test
    void limitsInFlightWorkAndReleasesPermits() {
        ConcurrencyGate gate = new ConcurrencyGate(2);

        assertThat(gate.tryAcquire()).isTrue();
        assertThat(gate.tryAcquire()).isTrue();
        assertThat(gate.tryAcquire()).isFalse();
        assertThat(gate.inUse()).isEqualTo(2);

        gate.release();

        assertThat(gate.inUse()).isEqualTo(1);
        assertThat(gate.tryAcquire()).isTrue();
    }

    @Test
    void timesOutWhenCapacityDoesNotBecomeAvailable() throws InterruptedException {
        ConcurrencyGate gate = new ConcurrencyGate(1);
        assertThat(gate.tryAcquire()).isTrue();

        long started = System.nanoTime();
        boolean acquired = gate.tryAcquire(60);
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;

        assertThat(acquired).isFalse();
        assertThat(elapsedMs).isGreaterThanOrEqualTo(40);
        gate.release();
    }

    @Test
    void capacityCanBeChangedAtRuntime() {
        ConcurrencyGate gate = new ConcurrencyGate(1);
        assertThat(gate.tryAcquire()).isTrue();
        assertThat(gate.tryAcquire()).isFalse();

        gate.setCapacity(3);

        assertThat(gate.capacity()).isEqualTo(3);
        assertThat(gate.tryAcquire()).isTrue();
        assertThat(gate.tryAcquire()).isTrue();
        assertThat(gate.tryAcquire()).isFalse();
    }
}

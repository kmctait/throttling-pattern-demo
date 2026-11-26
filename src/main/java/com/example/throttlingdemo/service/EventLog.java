package com.example.throttlingdemo.service;

import com.example.throttlingdemo.model.ThrottleEvent;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

@Component
public class EventLog {

    private static final int MAX_EVENTS = 100;

    private final Deque<ThrottleEvent> events = new ArrayDeque<>();

    public synchronized void add(ThrottleEvent event) {
        events.addFirst(event);
        while (events.size() > MAX_EVENTS) {
            events.removeLast();
        }
    }

    public synchronized List<ThrottleEvent> recent(int limit) {
        int capped = Math.max(1, Math.min(limit, MAX_EVENTS));
        return events.stream().limit(capped).toList();
    }
}

package com.example.throttlingdemo.model;

public record JobAccepted(String jobId, String state, int queuePosition, String pollUrl) {
}

package com.example.throttlingdemo.model;

import java.util.Map;

public record ThrottleResult(int status, Object body, Map<String, String> headers) {
}

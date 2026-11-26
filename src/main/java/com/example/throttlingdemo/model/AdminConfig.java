package com.example.throttlingdemo.model;

import java.util.Map;

public record AdminConfig(SystemLimits system, Map<String, TenantLimit> tenants) {
}

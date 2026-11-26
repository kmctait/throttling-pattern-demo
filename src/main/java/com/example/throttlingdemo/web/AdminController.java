package com.example.throttlingdemo.web;

import com.example.throttlingdemo.model.AdminConfig;
import com.example.throttlingdemo.model.SystemLimits;
import com.example.throttlingdemo.model.TenantLimitRequest;
import com.example.throttlingdemo.service.ThrottlingService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final ThrottlingService throttlingService;

    public AdminController(ThrottlingService throttlingService) {
        this.throttlingService = throttlingService;
    }

    @GetMapping("/config")
    public AdminConfig config() {
        return throttlingService.config();
    }

    @PutMapping("/config")
    public AdminConfig updateConfig(@RequestBody SystemLimits request) {
        try {
            return throttlingService.updateSystemLimits(request);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    @PutMapping("/tenants/{tenant}")
    public AdminConfig updateTenant(
            @PathVariable String tenant,
            @RequestBody TenantLimitRequest request) {
        try {
            return throttlingService.updateTenantLimit(tenant, request);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }
}

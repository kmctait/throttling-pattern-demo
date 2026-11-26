package com.example.throttlingdemo.web;

import com.example.throttlingdemo.core.Priority;
import com.example.throttlingdemo.core.ThrottleMode;
import com.example.throttlingdemo.model.JobView;
import com.example.throttlingdemo.service.ThrottlingService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.concurrent.CompletableFuture;

@RestController
@RequestMapping("/api")
public class ReportController {

    private final ThrottlingService throttlingService;

    public ReportController(ThrottlingService throttlingService) {
        this.throttlingService = throttlingService;
    }

    @PostMapping("/reports")
    public CompletableFuture<ResponseEntity<Object>> generateReport(
            @RequestHeader("X-Tenant-Id") String tenant,
            @RequestParam(defaultValue = "NORMAL") Priority priority,
            @RequestParam(defaultValue = "REJECT") ThrottleMode mode,
            @RequestParam(defaultValue = "1") int units) {

        return throttlingService.generate(tenant, priority, mode, units)
                .thenApply(result -> {
                    ResponseEntity.BodyBuilder builder = ResponseEntity.status(result.status());
                    result.headers().forEach((name, value) -> builder.header(name, value));
                    return builder.body(result.body());
                });
    }

    @GetMapping("/jobs/{jobId}")
    public ResponseEntity<JobView> getJob(@PathVariable String jobId) {
        JobView job = throttlingService.getJob(jobId);
        return job == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(job);
    }

    @GetMapping("/jobs")
    public List<JobView> recentJobs(@RequestParam(defaultValue = "20") int limit) {
        return throttlingService.recentJobs(limit);
    }
}

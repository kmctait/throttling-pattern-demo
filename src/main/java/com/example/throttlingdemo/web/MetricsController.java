package com.example.throttlingdemo.web;

import com.example.throttlingdemo.model.MetricsSnapshot;
import com.example.throttlingdemo.model.ThrottleEvent;
import com.example.throttlingdemo.service.ThrottlingService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api")
public class MetricsController {

    private final ThrottlingService throttlingService;

    public MetricsController(ThrottlingService throttlingService) {
        this.throttlingService = throttlingService;
    }

    @GetMapping("/metrics")
    public MetricsSnapshot metrics() {
        return throttlingService.metricsSnapshot();
    }

    @GetMapping("/events")
    public List<ThrottleEvent> events(@RequestParam(defaultValue = "30") int limit) {
        return throttlingService.recentEvents(limit);
    }
}

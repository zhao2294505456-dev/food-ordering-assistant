package com.project.platform.controller;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@Profile("cloudbase")
public class HealthController implements org.springframework.context.ApplicationListener<org.springframework.boot.context.event.ApplicationReadyEvent> {
    private final JdbcTemplate db;
    private volatile boolean ready;
    public HealthController(JdbcTemplate db) { this.db=db; }
    @Override public void onApplicationEvent(org.springframework.boot.context.event.ApplicationReadyEvent event) { ready=true; }
    @GetMapping("/healthz")
    public ResponseEntity<Map<String,String>> health() {
        if(!ready) return ResponseEntity.status(503).body(Map.of("status","DOWN"));
        try { db.queryForObject("SELECT 1", Integer.class); return ResponseEntity.ok(Map.of("status","UP")); }
        catch (Exception error) { return ResponseEntity.status(503).body(Map.of("status","DOWN")); }
    }
}

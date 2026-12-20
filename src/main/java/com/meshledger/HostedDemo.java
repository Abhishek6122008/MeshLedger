package com.meshledger;

import com.meshledger.service.DemoService;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.Map;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Terminal filter. No hosted request can reach the local simulator or investigator APIs. */
@Component
@Profile("hosted")
@Order(Ordered.HIGHEST_PRECEDENCE)
public class HostedDemo extends HttpFilter {
    private final DemoService demo;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final String origin;
    private long next;

    public HostedDemo(DemoService demo, JdbcTemplate db, ObjectMapper json, @Value("${PAGES_ORIGIN}") String origin) {
        this.demo = demo;
        this.db = db;
        this.json = json;
        this.origin = origin;
    }

    private synchronized boolean admit() {
        long now = System.nanoTime();
        if (next != 0 && now - next < 0) return false;
        next = now + 500_000_000L;
        return true;
    }

    @Override
    protected void doFilter(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws IOException {
        res.setHeader("Cache-Control", "no-store");
        res.setContentType("application/json");
        if (!"GET".equals(req.getMethod()) || req.getQueryString() != null) {
            res.setStatus(405);
            return;
        }
        // Keep Render probes independent of Neon auto-suspend.
        if ("/healthz".equals(req.getRequestURI())) {
            res.getWriter().write("{\"ok\":true}");
            return;
        }
        if (!"/demo".equals(req.getRequestURI()) || !origin.equals(req.getHeader("Origin"))) {
            res.setStatus(403);
            return;
        }
        res.setHeader("Access-Control-Allow-Origin", origin);
        if (!admit()) {
            res.setStatus(429);
            return;
        }
        try {
            Integer count = db.queryForObject("select count(*) from accounts", Integer.class);
            var packet = demo.createPacket("alice@demo", "bob@demo", BigDecimal.valueOf(500), "1234", 5);
            res.getWriter().write(json.writeValueAsString(Map.of("result",
                    count + " demo accounts\nPacket " + packet.getPacketId()
                    + "\nEncrypted preview\n" + packet.getCiphertext().substring(0, 48) + "…")));
        } catch (Exception unavailable) {
            res.setStatus(503);
        }
    }
}

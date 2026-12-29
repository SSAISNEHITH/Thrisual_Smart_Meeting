package com.example.meetingminutes;

import com.example.meetingminutes.util.SecuritySanitizer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SecurityAndAuthIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void enforcesSecurityHeadersAndRejectsUnauthenticatedAndCsrf() throws Exception {
        // Security headers on HTML entry
        mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Content-Security-Policy", containsString("script-src 'self'")))
                .andExpect(header().string("Permissions-Policy", containsString("microphone=(self)")));

        // Unauthenticated API access must return 401 JSON
        mockMvc.perform(get("/api/meetings"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        // Mutating request without CSRF token must return 403
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"a@b.com\",\"displayName\":\"Alice\",\"password\":\"Str0ngPass!123\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void ownerAuthLockoutAndMaliciousUploadAndSqliProtection() throws Exception {
        // Register owner account
        var regResult = mockMvc.perform(post("/api/auth/register").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "owner@example.com",
                                "displayName", "Workspace Owner",
                                "password", "VeryStrongPassword!2026"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.user.email").value("owner@example.com"))
                .andReturn();

        MockHttpSession session = (MockHttpSession) regResult.getRequest().getSession(false);

        // Second registration must be locked out (403)
        mockMvc.perform(post("/api/auth/register").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "attacker@example.com",
                                "displayName", "Attacker",
                                "password", "AnotherStrongPass!2026"
                        ))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("REGISTRATION_CLOSED"));

        // Invalid login returns uniform 401
        mockMvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "owner@example.com",
                                "password", "WrongPassword123!"
                        ))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));

        // Capabilities must honestly report unconfigured providers without exposing secret values
        mockMvc.perform(get("/api/capabilities").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transcription.configured").value(false))
                .andExpect(jsonPath("$.translation.configured").value(false))
                .andExpect(jsonPath("$.minutes.configured").value(false));

        // Create meeting (with XSS-like text stored safely as data, never executed)
        var created = mockMvc.perform(post("/api/meetings").with(csrf()).session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "Security Review <script>alert(1)</script>",
                                "meetingDate", "2026-12-28",
                                "description", "Testing input validation",
                                "participants", new String[]{"Alice"}
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String meetingId = objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asText();

        // SQL injection attempt via search returns 0 rows cleanly
        mockMvc.perform(get("/api/meetings").session(session).param("search", "' OR '1'='1' --"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meetings.length()").value(0));

        // Status filter allowlist validation
        mockMvc.perform(get("/api/meetings").session(session).param("status", "draft"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meetings.length()").value(1));
        mockMvc.perform(get("/api/meetings").session(session).param("status", "approved"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meetings.length()").value(0));
        mockMvc.perform(get("/api/meetings").session(session).param("status", "invalid;DROP TABLE meetings"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_STATUS"));

        // Reject spoofed EXE disguised as .wav (magic bytes)
        byte[] fakeExe = new byte[128];
        fakeExe[0] = 0x4D; // 'M'
        fakeExe[1] = 0x5A; // 'Z'
        mockMvc.perform(multipart("/api/meetings/{id}/audio", meetingId)
                        .file(new MockMultipartFile("audio", "voice.wav", "audio/wav", fakeExe))
                        .with(csrf()).session(session))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_AUDIO_FILE"));

        // Reject HTML/script payload disguised as .mp3
        byte[] htmlPayload = "<html><script>alert(1)</script></html>                         ".getBytes(StandardCharsets.UTF_8);
        mockMvc.perform(multipart("/api/meetings/{id}/audio", meetingId)
                        .file(new MockMultipartFile("audio", "note.mp3", "audio/mpeg", htmlPayload))
                        .with(csrf()).session(session))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_AUDIO_FILE"));

        // Reject empty file
        mockMvc.perform(multipart("/api/meetings/{id}/audio", meetingId)
                        .file(new MockMultipartFile("audio", "empty.wav", "audio/wav", new byte[0]))
                        .with(csrf()).session(session))
                .andExpect(status().isBadRequest());

        // Path traversal guard unit check
        Path base = Path.of("data/audio");
        assertThrows(SecurityException.class, () -> SecuritySanitizer.resolveContainedPath(base, "../application.properties"));
        assertThrows(SecurityException.class, () -> SecuritySanitizer.resolveContainedPath(base, "..\\secret.key"));
        assertThrows(SecurityException.class, () -> SecuritySanitizer.resolveContainedPath(base, "sub/file.wav"));
    }

    @Test
    void rateLimitsPipelineRunEndpointInAiBucket() throws Exception {
        var limits = new com.example.meetingminutes.config.AppProperties.RateLimit();
        limits.setAiPer15Min(2);
        var filter = new com.example.meetingminutes.config.RateLimitFilter(limits);
        var chain = new org.springframework.mock.web.MockFilterChain();

        for (int i = 0; i < 2; i++) {
            var req = new org.springframework.mock.web.MockHttpServletRequest("POST", "/api/meetings/abc/pipeline/run");
            req.setRemoteAddr("10.0.0.1");
            var res = new org.springframework.mock.web.MockHttpServletResponse();
            filter.doFilter(req, res, chain);
            org.junit.jupiter.api.Assertions.assertEquals(200, res.getStatus());
            chain = new org.springframework.mock.web.MockFilterChain();
        }

        var blockedReq = new org.springframework.mock.web.MockHttpServletRequest("POST", "/api/meetings/abc/pipeline/run");
        blockedReq.setRemoteAddr("10.0.0.1");
        var blockedRes = new org.springframework.mock.web.MockHttpServletResponse();
        filter.doFilter(blockedReq, blockedRes, chain);
        org.junit.jupiter.api.Assertions.assertEquals(429, blockedRes.getStatus());
        org.junit.jupiter.api.Assertions.assertTrue(blockedRes.getContentAsString().contains("RATE_LIMITED"));
    }
}

package com.scisketch.render.controller.v1;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.apache.commons.logging.Log;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.scisketch.render.service.AuthService;

import jakarta.servlet.http.HttpServletResponse;

@RestController
@RequestMapping("/auth/v1")
public class AuthController {
    private static final Logger LOGGER = Logger.getLogger(AuthController.class.getName());
    
    private AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/login")
    public void login(@RequestBody Map<String, Object> loginParams, HttpServletResponse response) {
        try {
            LOGGER.log(Level.INFO, "Login attempt: {0}", loginParams);
            ResponseEntity<?> responseEntity = authService.login(loginParams);
            LOGGER.log(Level.INFO, "Login Response: {0}", responseEntity.getStatusCode());
            if (responseEntity.getStatusCode() == HttpStatus.OK) {
                String jwtToken = ((Map<String, Object>) responseEntity.getBody()).get("token").toString();
                ResponseCookie jwtCookie = ResponseCookie.from("jwt_token", jwtToken)
                        .httpOnly(true)               // prevent JS access (secure)
                        .secure(false)                // set true if using HTTPS
                        .path("/")                    // cookie available to all paths
                        .maxAge(Duration.ofHours(1))  // cookie expiry same as token
                        .sameSite("Strict")           // or "Lax" if you need cross-site
                        .build();

                response.addHeader(HttpHeaders.SET_COOKIE, jwtCookie.toString());
                response.setContentType("application/json");
                response.getWriter().write("{\"status\": \"OK\"}");
            } else {
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                response.getWriter().write("{\"status\": \"UNAUTHORIZED\"}");
            }
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Exception while authenticating: {0}", e.getMessage());
            try {
                response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
                response.getWriter().write("{\"status\": \"ERROR\"}");
            } catch (IOException ioEx) {
                LOGGER.log(Level.SEVERE, "Error writing response: {0}", ioEx.getMessage());
            }
        }   
    }
}

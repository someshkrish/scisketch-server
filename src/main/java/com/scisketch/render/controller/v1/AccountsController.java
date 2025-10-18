package com.scisketch.render.controller.v1;

import com.scisketch.render.service.AccountsService;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

@RestController
@RequestMapping("/accounts/v1")
public class AccountsController {
    private static final Logger LOGGER = Logger.getLogger(AccountsController.class.getName());
    private final AccountsService accountsService;

    public AccountsController(AccountsService accountsService) {
        this.accountsService = accountsService;
    }

    @PostMapping("/create")
    public void createAccount(@RequestBody Map<String, Object> signupParams, HttpServletResponse response) {
        try {
            Logger.getLogger(AccountsController.class.getName()).info("Signup Params: " + signupParams);
            String jwtToken = accountsService.createAccount(signupParams);
        
            ResponseCookie jwtCookie = ResponseCookie.from("jwt_token", jwtToken)
                    .httpOnly(true)               // prevent JS access (secure)
                    .secure(false)                // set true if using HTTPS
                    .path("/")                    // cookie available to all paths
                    .maxAge(Duration.ofHours(1))  // cookie expiry same as token
                    .sameSite("Strict")           // or "Lax" if you need cross-site
                    .build();

            response.addHeader(HttpHeaders.SET_COOKIE, jwtCookie.toString());

            // You can also return a JSON response if needed
            response.setContentType("application/json");
            response.getWriter().write("{\"status\": \"OK\"}");
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Exception while creating account: {0}", e.getMessage());
            try {
                response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
                response.getWriter().write("{\"status\": \"ERROR\"}");
            } catch (IOException ioEx) {
                LOGGER.log(Level.SEVERE, "Error writing response: {0}", ioEx.getMessage());
            }
        }   
        
    }

    @GetMapping("/details/{id}")
    public void getAccountDetails(@PathVariable String id, HttpServletResponse response) {
        try {
            String accountDetails = accountsService.getAccountDetails(id);
            response.setContentType("application/json");
            response.getWriter().write(accountDetails);
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Exception while fetching account details: {0}", e.getMessage());
            try {
                response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
                response.getWriter().write("{\"status\": \"ERROR\"}");
            } catch (IOException ioEx) {
                LOGGER.log(Level.SEVERE, "Error writing response: {0}", ioEx.getMessage());
            }
        }
    }
}
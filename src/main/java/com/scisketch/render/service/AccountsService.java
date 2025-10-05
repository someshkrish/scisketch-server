package com.scisketch.render.service;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.scisketch.render.service.RepositoryService.OrganizationsRepositoryService;
import com.scisketch.render.service.RepositoryService.PasswordRepositoryService;
import com.scisketch.render.service.RepositoryService.UsersRepositoryService;

import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

@Service
public class AccountsService {
    private static final Logger LOGGER = Logger.getLogger(AccountsService.class.getName());
    private final PasswordEncoder passwordEncoder;
    private final OrganizationsRepositoryService orgService;
    private final PasswordRepositoryService passwordService;
    private final UsersRepositoryService userService;

    public AccountsService(PasswordEncoder bCryptPasswordEncoder, OrganizationsRepositoryService orgService, PasswordRepositoryService passwordService, UsersRepositoryService userService ) {
        this.passwordEncoder = bCryptPasswordEncoder;
        this.orgService = orgService;
        this.passwordService = passwordService;
        this.userService = userService;
    }

    public String createAccount(Map<String, Object> signupParams) {
        String status = "OK";
        try {
            String userName = (String) signupParams.get("userName");
            String userMailId = (String) signupParams.get("emailId");
            String password = (String) signupParams.get("password");
            String encodedPassword = passwordEncoder.encode(password);
            String orgName = (String) signupParams.get("orgName");

            String orgId = orgService.addNewOrganization(orgName);
            String userId = userService.addNewUser(userName, userMailId, orgService.getOrganizationById(orgId));
            passwordService.addNewPassword(userId, encodedPassword);

        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Exception while creating account: {0}", e.getMessage());
            status = "ERROR";
        }
        return status;
    }
}

package com.scisketch.render.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.scisketch.render.modal.Organizations;
import com.scisketch.render.modal.Password;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.OrganizationsRepository;
import com.scisketch.render.repository.PasswordRepository;
import com.scisketch.render.repository.UsersRepository;

import jakarta.transaction.Transactional;

public class RepositoryService {
    @Component
    public static class OrganizationsRepositoryService {
        @Autowired
        private OrganizationsRepository organizationsRepository;

        @Transactional
        public String addNewOrganization(String orgName) {
            Organizations org = new Organizations();
            org.setOrgName(orgName);
            organizationsRepository.save(org);
            return org.getOrgId();
        }

        @Transactional
        public Organizations getOrganizationById(String orgId) {
            return organizationsRepository.findByOrgId(orgId);
        }
    }

    @Component
    public static class UsersRepositoryService {
        @Autowired
        private UsersRepository usersRepository;
        
        @Transactional
        public String addNewUser(String userName, String emailId, Organizations orgId) {
            Users user = new Users();
            user.setUserName(userName);
            user.setUserMail(emailId);
            user.setOrgId(orgId);
            usersRepository.save(user);
            return user.getId();
        }

        @Transactional
        public Users getUserByEmail(String emailId) {
            return usersRepository.findByUserMail(emailId); 
        }

        @Transactional
        public boolean checkUserInOrg(String userId, String orgId) {
            return usersRepository.existsByIdAndOrgId_OrgId(userId, orgId);
        }
    }

    @Component
    public static class PasswordRepositoryService {
        @Autowired
        private PasswordRepository passwordRepository;

        @Transactional
        public void addNewPassword(String userId, String passwordHash) {
            Password pwd = new Password();
            pwd.setUserId(userId);
            pwd.setPasswordHash(passwordHash);
            passwordRepository.save(pwd);
        }       

        @Transactional
        public String getPasswordByUserId(String userId) {  
            Password pwd = passwordRepository.findPasswordByUserId(userId);
            return pwd != null ? pwd.getPasswordHash() : null;
        }
    }
}

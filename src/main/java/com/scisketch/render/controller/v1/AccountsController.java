package com.scisketch.render.controller.v1;

import com.scisketch.render.service.AccountsService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.logging.Logger;

@RestController
@RequestMapping("/accounts/v1")
public class AccountsController {
    private final AccountsService accountsService;

    public AccountsController(AccountsService accountsService) {
        this.accountsService = accountsService;
    }

    @PostMapping("/signup")
    public String createAccount(@RequestBody Map<String, Object> signupParams) {
        Logger.getLogger(AccountsController.class.getName()).info("Signup Params: " + signupParams);
        return accountsService.createAccount(signupParams);
    }

}

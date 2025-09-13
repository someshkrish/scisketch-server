package com.scisketch.render.controller;

import com.scisketch.render.modal.Illustrations;
import com.scisketch.render.service.IllustrationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/illustrations")
public class IllustrationController {

    @Autowired
    private IllustrationService illustrationService;

    @GetMapping
    public ResponseEntity<List<Illustrations>> getAllIllustrations() {
        List<Illustrations> illustrations = illustrationService.getAllIllustrations();
        return ResponseEntity.ok(illustrations);
    }
}


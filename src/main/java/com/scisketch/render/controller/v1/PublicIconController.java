package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.repository.FileAssetRepository;
import com.scisketch.render.service.IconKeyCodec;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Phase 3e -- read-only listing of published icons for any signed-in user
 * (not just admins), so the client's icon library can show them alongside
 * the bundled assets. Deliberately separate from AdminIconController: that
 * controller sits entirely under SecurityConfig's ADMIN-only /admin/**
 * prefix, so a non-admin route can't live there. This one falls under the
 * default .anyRequest().authenticated() rule -- any signed-in user, exactly
 * the audience "published by SciSketch" means. Bytes are already fetchable
 * by any signed-in user via the existing /s3/download/{fileId} (isPublic
 * short-circuits ownership); this endpoint only adds the missing piece,
 * knowing which fileIds exist.
 */
@RestController
@RequestMapping("/icons/v1")
public class PublicIconController {

    private final FileAssetRepository fileAssetRepository;

    public PublicIconController(FileAssetRepository fileAssetRepository) {
        this.fileAssetRepository = fileAssetRepository;
    }

    @GetMapping("/published")
    public ResponseEntity<?> listPublished() {
        List<FileAsset> icons = fileAssetRepository.findByCategoryOrderByCreatedAtDesc(FileCategory.ICON);
        return ResponseEntity.ok(icons.stream().map(IconKeyCodec::toDto).toList());
    }
}

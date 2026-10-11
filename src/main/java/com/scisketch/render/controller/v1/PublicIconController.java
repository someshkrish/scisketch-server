package com.scisketch.render.controller.v1;

import com.scisketch.render.security.apitoken.TokenScope;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Icon;
import com.scisketch.render.modal.IconCategory;
import com.scisketch.render.modal.IconPart;
import com.scisketch.render.modal.IconSubcategory;
import com.scisketch.render.modal.IconTag;
import com.scisketch.render.repository.FileAssetRepository;
import com.scisketch.render.repository.IconCategoryRepository;
import com.scisketch.render.repository.IconPartRepository;
import com.scisketch.render.repository.IconRepository;
import com.scisketch.render.repository.IconSubcategoryRepository;
import com.scisketch.render.repository.IconTagRepository;
import com.scisketch.render.service.IconKeyCodec;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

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
 *
 * <p>Phase 11a adds /taxonomy -- the backend-served category/subcategory
 * list from SciSketch_Taxonomy_v1.docx §2 (seeded by V4), so the client
 * never carries its own hardcoded copy of it (a hard repo rule). Any
 * signed-in user can reach it, same as /published: the publish form needs
 * it and so does category browsing.</p>
 *
 * <p>Phase 11e -- /published now includes each icon's secondary tags, so
 * the icon panel can implement §4's OR-matching (an icon appears under its
 * primary category and every secondary tag's category).</p>
 *
 * <p>Phase 11g -- /published now also includes each icon's indexed parts,
 * so the icon panel can surface them as separately searchable/placeable
 * items (11f marks them, this controller's admin counterpart indexes them
 * at publish time).</p>
 */
@RestController
@RequestMapping("/icons/v1")
public class PublicIconController {

    private final FileAssetRepository fileAssetRepository;
    private final IconCategoryRepository iconCategoryRepository;
    private final IconSubcategoryRepository iconSubcategoryRepository;
    private final IconRepository iconRepository;
    private final IconTagRepository iconTagRepository;
    private final IconPartRepository iconPartRepository;

    public PublicIconController(FileAssetRepository fileAssetRepository,
            IconCategoryRepository iconCategoryRepository,
            IconSubcategoryRepository iconSubcategoryRepository,
            IconRepository iconRepository,
            IconTagRepository iconTagRepository,
            IconPartRepository iconPartRepository) {
        this.fileAssetRepository = fileAssetRepository;
        this.iconCategoryRepository = iconCategoryRepository;
        this.iconSubcategoryRepository = iconSubcategoryRepository;
        this.iconRepository = iconRepository;
        this.iconTagRepository = iconTagRepository;
        this.iconPartRepository = iconPartRepository;
    }

    @TokenScope("library:read")
    @GetMapping("/published")
    public ResponseEntity<?> listPublished() {
        List<FileAsset> icons = fileAssetRepository.findByCategoryOrderByCreatedAtDesc(FileCategory.ICON);
        return ResponseEntity.ok(icons.stream().map(this::toDtoForFile).toList());
    }

    private Map<String, Object> toDtoForFile(FileAsset file) {
        // Every ICON file is created together with its Icon row (AdminIconController.upload).
        Icon icon = iconRepository.findByFile_Id(file.getId())
                .orElseThrow(() -> new IllegalStateException("Icon file " + file.getId() + " has no icons row"));
        List<IconTag> tags = iconTagRepository.findByIcon_Id(icon.getId());
        List<IconPart> parts = iconPartRepository.findByIcon_IdOrderBySortOrderAsc(icon.getId());
        return IconKeyCodec.toDto(file, icon, tags, parts);
    }

    @TokenScope("library:read")
    @GetMapping("/taxonomy")
    public ResponseEntity<?> taxonomy() {
        List<IconSubcategory> subcategories = iconSubcategoryRepository.findAllByOrderByCategorySlugAscSortOrderAsc();
        Map<String, List<IconSubcategory>> byCategory = subcategories.stream()
                .collect(Collectors.groupingBy(IconSubcategory::getCategorySlug, LinkedHashMap::new, Collectors.toList()));

        List<Map<String, Object>> result = iconCategoryRepository.findAllByOrderBySortOrderAsc().stream()
                .map(category -> toDto(category, byCategory.getOrDefault(category.getSlug(), List.of())))
                .toList();
        return ResponseEntity.ok(result);
    }

    private static Map<String, Object> toDto(IconCategory category, List<IconSubcategory> subcategories) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("slug", category.getSlug());
        dto.put("name", category.getName());
        dto.put("subcategories", subcategories.stream().map(PublicIconController::toDto).toList());
        return dto;
    }

    private static Map<String, Object> toDto(IconSubcategory subcategory) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("slug", subcategory.getSlug());
        dto.put("name", subcategory.getName());
        return dto;
    }
}

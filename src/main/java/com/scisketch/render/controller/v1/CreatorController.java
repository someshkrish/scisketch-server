package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.CreatorDTO;
import com.scisketch.render.modal.Users;
import com.scisketch.render.modal.PublishedSketch;
import com.scisketch.render.modal.UserToPublishedSketchesMapping;
import com.scisketch.render.modal.PreviewDTO;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.repository.UserToPublishedSketchesMappingRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/creator/v1")
public class CreatorController {

    private final UsersRepository usersRepository;
    private final UserToPublishedSketchesMappingRepository mappingRepository;

    public CreatorController(
            UsersRepository usersRepository,
            UserToPublishedSketchesMappingRepository mappingRepository) {
        this.usersRepository = usersRepository;
        this.mappingRepository = mappingRepository;
    }

    private PreviewDTO toPreviewDTO(PublishedSketch ps) {
        String name = ps.getName();
        String styleType = null;
        String gradient = null;

        if (name != null) {
            if (name.contains("Peripheral Nerve Injury Model")) {
                styleType = "nerve-model";
                gradient = "linear-gradient(135deg, #1e3c72 0%, #2a5298 100%)";
            } else if (name.contains("Ethosomal Drug Delivery System")) {
                styleType = "drug-delivery";
                gradient = "linear-gradient(135deg, #0ba360 0%, #3cba92 100%)";
            } else if (name.contains("Impaired Gut Membrane")) {
                styleType = "gut-membrane";
                gradient = "linear-gradient(135deg, #e65c00 0%, #F9D423 100%)";
            } else if (name.contains("Genome-Editing Macromolecules")) {
                styleType = "genome-editing";
                gradient = "linear-gradient(135deg, #11998e 0%, #38ef7d 100%)";
            } else if (name.contains("Malignant Glioma")) {
                styleType = "glioma";
                gradient = "linear-gradient(135deg, #da22ff 0%, #9114ff 100%)";
            } else if (name.contains("University of Oslo")) {
                styleType = "oslo";
                gradient = "linear-gradient(135deg, #f5f7f3 0%, #eaece6 100%)";
            } else if (name.contains("Classic Landscape 1")) {
                styleType = "landscape-1";
                gradient = "linear-gradient(135deg, #253f34 0%, #172721 100%)";
            } else if (name.contains("Anatomy and Clinical Portrait")) {
                styleType = "portrait-1";
                gradient = "linear-gradient(135deg, #f5f7f3 0%, #e1e4dc 100%)";
            }
        }

        if (gradient == null) {
            gradient = "linear-gradient(135deg, #95ce3c 0%, #8b2c23 100%)";
        }

        String thumbUrl = (ps.getThumbnailPath() != null && !ps.getThumbnailPath().isEmpty())
                ? "/api/s3/download/" + ps.getThumbnailPath()
                : null;

        return new PreviewDTO(
                ps.getId(),
                ps.getName(),
                thumbUrl,
                gradient,
                styleType
        );
    }

    @GetMapping
    public ResponseEntity<Page<CreatorDTO>> getCreators(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) String search) {
        
        Pageable pageable = PageRequest.of(page, size);
        Page<Users> usersPage;
        if (search != null && !search.trim().isEmpty()) {
            usersPage = usersRepository.findCreatorsBySearch(search.trim(), pageable);
        } else {
            usersPage = usersRepository.findAllCreators(pageable);
        }

        Page<CreatorDTO> dtoPage = usersPage.map(user -> {
            // Get all published sketches mapped to this user
            List<UserToPublishedSketchesMapping> mappings = mappingRepository.findByUserId(user.getId());

            // Extract the published sketches, sort them by usageCount descending
            List<PublishedSketch> publications = mappings.stream()
                    .map(UserToPublishedSketchesMapping::getPublishedSketch)
                    .filter(ps -> ps != null)
                    .sorted((ps1, ps2) -> {
                        int count1 = (ps1.getMetrics() != null) ? ps1.getMetrics().getUsageCount() : 0;
                        int count2 = (ps2.getMetrics() != null) ? ps2.getMetrics().getUsageCount() : 0;
                        return Integer.compare(count2, count1); // descending order
                    })
                    .collect(Collectors.toList());

            // Select top 5 publication thumbnails
            List<PreviewDTO> previews = new ArrayList<>();
            for (int i = 0; i < Math.min(5, publications.size()); i++) {
                previews.add(toPreviewDTO(publications.get(i)));
            }

            boolean verified = "Akiko Iwasaki".equals(user.getDisplayName()) 
                    || "Amina Tucak-Smajić".equals(user.getDisplayName());

            String titleStr;
            if (user.getTitle() != null && !user.getTitle().isEmpty()) {
                titleStr = user.getTitle();
                if (user.getInstitution() != null && !user.getInstitution().isEmpty()) {
                    titleStr += " at " + user.getInstitution();
                }
            } else {
                titleStr = "Independent Researcher";
            }

            return new CreatorDTO(
                    user.getId(),
                    user.getDisplayName() != null ? user.getDisplayName() : user.getEmail(),
                    user.getProfileImageUrl() != null ? user.getProfileImageUrl() : "https://images.unsplash.com/photo-1535713875002-d1d0cf377fde?auto=format&fit=crop&w=100&q=80",
                    titleStr,
                    verified,
                    previews
            );
        });

        return ResponseEntity.ok(dtoPage);
    }
}

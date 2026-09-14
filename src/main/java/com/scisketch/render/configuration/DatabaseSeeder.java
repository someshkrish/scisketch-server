package com.scisketch.render.configuration;

import com.scisketch.render.modal.*;
import com.scisketch.render.repository.*;
import com.scisketch.render.service.FileService;
import com.scisketch.render.service.OrganizationService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

@Component
public class DatabaseSeeder implements CommandLineRunner {
    private static final Logger LOGGER = Logger.getLogger(DatabaseSeeder.class.getName());

    @Value("${ADMIN_SEED_EMAIL:}")
    private String adminSeedEmail;

    private final SketchRepository sketchRepository;
    private final UsersRepository usersRepository;
    private final PublishedSketchRepository publishedSketchRepository;
    private final PublishedSketchMetaRepository publishedSketchMetaRepository;
    private final PublishedSketchMetricsRepository publishedSketchMetricsRepository;
    private final UserToPublishedSketchesMappingRepository userToPublishedSketchesMappingRepository;
    private final FileService fileService;
    private final OrganizationService organizationService;
    private final OrgStaffRepository orgStaffRepository;

    public DatabaseSeeder(
            SketchRepository sketchRepository,
            UsersRepository usersRepository,
            PublishedSketchRepository publishedSketchRepository,
            PublishedSketchMetaRepository publishedSketchMetaRepository,
            PublishedSketchMetricsRepository publishedSketchMetricsRepository,
            UserToPublishedSketchesMappingRepository userToPublishedSketchesMappingRepository,
            FileService fileService,
            OrganizationService organizationService,
            OrgStaffRepository orgStaffRepository) {
        this.sketchRepository = sketchRepository;
        this.usersRepository = usersRepository;
        this.publishedSketchRepository = publishedSketchRepository;
        this.publishedSketchMetaRepository = publishedSketchMetaRepository;
        this.publishedSketchMetricsRepository = publishedSketchMetricsRepository;
        this.userToPublishedSketchesMappingRepository = userToPublishedSketchesMappingRepository;
        this.fileService = fileService;
        this.organizationService = organizationService;
        this.orgStaffRepository = orgStaffRepository;
    }

    @Override
    public void run(String... args) throws Exception {
        seedAdminRole();

        // Only seed if we don't have enough templates seeded and verified creators exist
        if (publishedSketchRepository.count() > 5 && usersRepository.existsByEmailIgnoreCase("akiko.iwasaki@yale.edu")) {
            LOGGER.info("Templates database already seeded.");
            return;
        }

        if (!usersRepository.existsByEmailIgnoreCase("akiko.iwasaki@yale.edu")) {
            LOGGER.info("Verified creator users not found. Cleaning old templates and re-seeding...");
            userToPublishedSketchesMappingRepository.deleteAll();
            publishedSketchMetricsRepository.deleteAll();
            publishedSketchMetaRepository.deleteAll();
            publishedSketchRepository.deleteAll();
        }

        LOGGER.info("Seeding templates database...");

        // Resolve first user to act as publisher/creator of templates
        List<Users> allUsers = usersRepository.findAll();
        if (allUsers.isEmpty()) {
            LOGGER.warning("No users found to associate templates with.");
            return;
        }
        Users defaultUser = allUsers.get(0);

        // Seed Illustrations (Type 1)
        seedTemplate(defaultUser, "Developing a 3D ex vivo Peripheral Nerve Injury Model", 1, "Anatomy & Clinical",
                "This figure template is assembled using dynamic BioRender assets (icons, lines, shapes and/or text) and is fully editable.",
                "Akiko Iwasaki", "https://images.unsplash.com/photo-1573496359142-b8d87734a5a2?auto=format&fit=crop&w=100&q=80",
                "Yamada K, Iwasaki A. Ex vivo modeling of peripheral nerve injuries and nerve repair options. Journal of neuroscience research. 2021;99:1120-1135.",
                230, 45);

        seedTemplate(defaultUser, "Ethosomal Drug Delivery System Production", 1, "AI & Drug Discovery",
                "This figure template represents ethosomal production pathways for clinical drug delivery, containing transdermal liposome vesicles.",
                "Samara Ona", "https://images.unsplash.com/photo-1580489944761-15a19d654956?auto=format&fit=crop&w=100&q=80",
                "Abdulbaqi IM, Darwis Y, Khan NA, Assi RA, Khan AA. Ethosomal nanocarriers: the impact of constituents and formulation techniques on ethosomal properties, in vivo studies, and clinical trials. International journal of nanomedicine. 2016 May 25;2279-304.",
                255, 62);

        seedTemplate(defaultUser, "Impaired Gut Membrane with Bacteria (Layout)", 1, "Top Disease Mechanisms",
                "Villi cell structure of the gut showing epithelial tissue impairment, mucosal pathways and bacterial invasion mechanisms.",
                "Amina Tucak-Smajić", "https://images.unsplash.com/photo-1534528741775-53994a69daeb?auto=format&fit=crop&w=100&q=80",
                "Tucak-Smajić A, et al. Gut membrane permeability and microbiome markers in chronic inflammatory conditions. Frontiers in cellular microbiology. 2022;12:872-885.",
                180, 94);

        seedTemplate(defaultUser, "Delivery Strategies of Genome-Editing Macromolecules", 1, "AI & Drug Discovery",
                "Comprehensive biological pathways comparing lipid nanoparticle (LNP), electroporation, and viral delivery options for Cas9.",
                "Nick Delrose", "https://images.unsplash.com/photo-1507003211169-0a1dd7228f2d?auto=format&fit=crop&w=100&q=80",
                "Delrose N. Delivery mechanisms for CRISPR-Cas9 genome editing tools. Nature biotechnology reviews. 2023;41:140-155.",
                95, 38);

        seedTemplate(defaultUser, "GO-or-GROW Dichotomy in Malignant Glioma", 1, "Cancer",
                "Illustration of signal transduction mechanisms regulating cellular motility vs proliferation in brain cancer stem cells.",
                "Nick Delrose", "https://images.unsplash.com/photo-1507003211169-0a1dd7228f2d?auto=format&fit=crop&w=100&q=80",
                "Cancer Cell Motility vs Proliferation research publication. 2020;18:412-426.",
                72, 19);

        // Seed Posters (Type 3)
        seedTemplate(defaultUser, "University of Oslo - Centre of Molecular Medicine Research Day", 3, "Landscape",
                "Classic Oslo research poster blueprint with a large side pane and two main columns for text, graphs, and molecular structures.",
                "Akiko Iwasaki", "https://images.unsplash.com/photo-1573496359142-b8d87734a5a2?auto=format&fit=crop&w=100&q=80",
                "University of Oslo - Centre of Excellence PRIMA",
                104, 15);

        seedTemplate(defaultUser, "Classic Landscape 1 - Horizontal Scientific Poster Grid Layout", 3, "Landscape",
                "Horizontal scientific poster layout with standard triple column divisions, ideal for biology and clinical medicine studies.",
                "Samara Ona", "https://images.unsplash.com/photo-1580489944761-15a19d654956?auto=format&fit=crop&w=100&q=80",
                "Standard Academic Layout Consortium",
                310, 48);

        seedTemplate(defaultUser, "Anatomy and Clinical Portrait Poster template", 3, "Portrait",
                "Standard portrait-format poster layout with double column divisions and a footer banner, ideal for case reports.",
                "Amina Tucak-Smajić", "https://images.unsplash.com/photo-1534528741775-53994a69daeb?auto=format&fit=crop&w=100&q=80",
                "Anatomy & Clinical Poster Templates Association",
                142, 22);

        LOGGER.info("Seeding completed successfully.");
    }

    /** Grants OrgStaff for the seed user's home org — replaces the old platform-wide
     * UserRole.ADMIN seed (see DOCUMENTATION.md §11: staff is org-scoped now). */
    private void seedAdminRole() {
        if (adminSeedEmail == null || adminSeedEmail.isBlank()) {
            LOGGER.info("ADMIN_SEED_EMAIL not set; skipping staff seed.");
            return;
        }
        usersRepository.findByEmailIgnoreCase(adminSeedEmail).ifPresentOrElse(user -> {
            if (user.getLastActiveOrg() == null) {
                organizationService.createHomeOrgFor(user);
                user = usersRepository.save(user);
            }
            String orgId = user.getLastActiveOrg().getId();
            if (!orgStaffRepository.existsByOrg_IdAndUser_Id(orgId, user.getId())) {
                OrgStaff staff = new OrgStaff();
                staff.setOrg(user.getLastActiveOrg());
                staff.setUser(user);
                staff.setGrantedBy(user);
                staff.setGrantedAt(LocalDateTime.now());
                orgStaffRepository.save(staff);
                LOGGER.info("Granted org staff to " + adminSeedEmail + " for their home org.");
            }
        }, () -> LOGGER.warning("ADMIN_SEED_EMAIL user not found yet: " + adminSeedEmail));
    }

    private Users getOrCreateUserForAuthor(String authorName, String authorAvatar) {
        String email;
        String title;
        String institution;
        if ("Akiko Iwasaki".equals(authorName)) {
            email = "akiko.iwasaki@yale.edu";
            title = "Sterling Professor at Yale University";
            institution = "School of Medicine";
        } else if ("Amina Tucak-Smajić".equals(authorName)) {
            email = "amina.tucak@unsa.ba";
            title = "Senior Research Assistant at University of Sarajevo";
            institution = "Dept of Genetics";
        } else if ("Samara Ona".equals(authorName)) {
            email = "samara.ona@biorender.com";
            title = "Lead Scientific Designer at BioRender";
            institution = "Labs London";
        } else if ("Nick Delrose".equals(authorName)) {
            email = "nick.delrose@biorender.com";
            title = "Senior Illustrator";
            institution = "BioRender";
        } else {
            email = authorName.toLowerCase().replace(" ", ".") + "@example.com";
            title = "Research Scientist";
            institution = "Scientific Institute";
        }

        return usersRepository.findByEmailIgnoreCase(email).orElseGet(() -> {
            Users u = new Users();
            u.setEmail(email);
            u.setDisplayName(authorName);
            u.setProfileImageUrl(authorAvatar);
            u.setTitle(title);
            u.setInstitution(institution);
            return usersRepository.save(u);
        });
    }

    private void seedTemplate(
            Users dummyOwner, String name, int type, String category, String description,
            String authorName, String authorAvatar, String extraText, int viewCount, int usageCount) {
        try {
            Users owner = getOrCreateUserForAuthor(authorName, authorAvatar);
            // 1. Create underlying Sketch
            Sketch sketch = new Sketch();
            sketch.setOwner(owner);
            sketch.setName(name);
            sketch.setType(type);
            sketch = sketchRepository.save(sketch);

            // Upload minimal empty json to S3 for template copy compatibility
            String s3Key = "sketches/" + owner.getId() + "/" + sketch.getId() + "/scenegraph.json";
            byte[] emptyJson = "{\"slides\":[]}".getBytes();
            FileAsset sketchFile = fileService.upload("protein-assets", s3Key, emptyJson, "application/json", owner,
                    FileCategory.SKETCH);
            sketch.setFile(sketchFile);
            sketchRepository.save(sketch);

            // 2. Create PublishedSketch
            String publishedId = UUID.randomUUID().toString();
            PublishedSketch ps = new PublishedSketch();
            ps.setId(publishedId);
            ps.setSketch(sketch);
            ps.setName(name);
            ps.setType(type);
            ps.setCategory(category);

            // Reuse the same underlying file — the seeder deliberately points both at the identical object.
            ps.setSketchFile(sketchFile);
            ps = publishedSketchRepository.save(ps);

            // 3. Create Meta (description + references/acknowledgements)
            PublishedSketchMeta meta = new PublishedSketchMeta();
            meta.setPublishedSketch(ps);
            meta.setDescription(description);
            if (type == 1) {
                meta.setReferencesText(extraText);
            } else {
                meta.setAcknowledgements(extraText);
            }
            publishedSketchMetaRepository.save(meta);

            // 4. Create Metrics
            PublishedSketchMetrics metrics = new PublishedSketchMetrics();
            metrics.setPublishedSketch(ps);
            metrics.setViewCount(viewCount);
            metrics.setUsageCount(usageCount);
            metrics.setLikeCount(viewCount / 10);
            publishedSketchMetricsRepository.save(metrics);

            // 5. Create Mapping
            UserToPublishedSketchesMapping mapping = new UserToPublishedSketchesMapping();
            mapping.setUser(owner);
            mapping.setSketch(sketch);
            mapping.setPublishedSketch(ps);
            userToPublishedSketchesMappingRepository.save(mapping);
            
            // Update publisher details for seed template via display name
            if (owner.getDisplayName() == null || owner.getDisplayName().isEmpty()) {
                owner.setDisplayName("Somesh Selvakumar");
                usersRepository.save(owner);
            }

        } catch (Exception e) {
            LOGGER.severe("Failed to seed template: " + name + ", error: " + e.getMessage());
        }
    }
}

package com.scisketch.render.configuration;

import com.scisketch.render.modal.*;
import com.scisketch.render.repository.*;
import com.scisketch.render.service.FileService;
import com.scisketch.render.service.OrganizationService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.logging.Logger;

@Component
public class DatabaseSeeder implements CommandLineRunner {
    private static final Logger LOGGER = Logger.getLogger(DatabaseSeeder.class.getName());

    @Value("${ADMIN_SEED_EMAIL:}")
    private String adminSeedEmail;

    /** Demo templates are local-dev fixtures (empty scene graphs, made-up metrics), so they
     * are off unless a profile turns them on; application-dev.properties does. */
    @Value("${app.seed.demo-templates:false}")
    private boolean seedDemoTemplates;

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

        if (!seedDemoTemplates) {
            return;
        }
        // Seed only into an empty gallery. Never delete: anything already published stays.
        if (publishedSketchRepository.count() > 0) {
            LOGGER.info("Template gallery not empty; skipping demo template seed.");
            return;
        }

        LOGGER.info("Seeding demo templates...");

        // Illustrations (Type 1)
        seedTemplate("Developing a 3D ex vivo Peripheral Nerve Injury Model", 1, "Anatomy & Clinical",
                "This figure template is assembled using dynamic SciSketch assets (icons, lines, shapes and/or text) and is fully editable.",
                DEMO_AUTHOR_A, DEMO_REFERENCE, 230, 45);

        seedTemplate("Ethosomal Drug Delivery System Production", 1, "AI & Drug Discovery",
                "This figure template represents ethosomal production pathways for clinical drug delivery, containing transdermal liposome vesicles.",
                DEMO_AUTHOR_B, DEMO_REFERENCE, 255, 62);

        seedTemplate("Impaired Gut Membrane with Bacteria (Layout)", 1, "Top Disease Mechanisms",
                "Villi cell structure of the gut showing epithelial tissue impairment, mucosal pathways and bacterial invasion mechanisms.",
                DEMO_AUTHOR_C, DEMO_REFERENCE, 180, 94);

        seedTemplate("Delivery Strategies of Genome-Editing Macromolecules", 1, "AI & Drug Discovery",
                "Comprehensive biological pathways comparing lipid nanoparticle (LNP), electroporation, and viral delivery options for Cas9.",
                DEMO_AUTHOR_A, DEMO_REFERENCE, 95, 38);

        seedTemplate("GO-or-GROW Dichotomy in Malignant Glioma", 1, "Cancer",
                "Illustration of signal transduction mechanisms regulating cellular motility vs proliferation in brain cancer stem cells.",
                DEMO_AUTHOR_B, DEMO_REFERENCE, 72, 19);

        // Posters (Type 3)
        seedTemplate("Research Day Poster - Side Pane and Two Columns", 3, "Landscape",
                "Research poster blueprint with a large side pane and two main columns for text, graphs, and molecular structures.",
                DEMO_AUTHOR_C, DEMO_ACKNOWLEDGEMENT, 104, 15);

        seedTemplate("Classic Landscape 1 - Horizontal Scientific Poster Grid Layout", 3, "Landscape",
                "Horizontal scientific poster layout with standard triple column divisions, ideal for biology and clinical medicine studies.",
                DEMO_AUTHOR_A, DEMO_ACKNOWLEDGEMENT, 310, 48);

        seedTemplate("Anatomy and Clinical Portrait Poster template", 3, "Portrait",
                "Standard portrait-format poster layout with double column divisions and a footer banner, ideal for case reports.",
                DEMO_AUTHOR_B, DEMO_ACKNOWLEDGEMENT, 142, 22);

        LOGGER.info("Demo template seed completed.");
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

    /** A fictional demo author. Emails use the reserved example.com domain so no seeded
     * account can collide with, or impersonate, a real person or company. */
    private record DemoAuthor(String name, String email, String title, String institution) {}

    private static final DemoAuthor DEMO_AUTHOR_A =
            new DemoAuthor("Demo Author A", "demo.author.a@example.com", "Research Scientist", "Example Institute");
    private static final DemoAuthor DEMO_AUTHOR_B =
            new DemoAuthor("Demo Author B", "demo.author.b@example.com", "Scientific Illustrator", "Example Institute");
    private static final DemoAuthor DEMO_AUTHOR_C =
            new DemoAuthor("Demo Author C", "demo.author.c@example.com", "Postdoctoral Fellow", "Example University");

    private static final String DEMO_REFERENCE = "Placeholder reference for a locally seeded demo template.";
    private static final String DEMO_ACKNOWLEDGEMENT = "Placeholder acknowledgement for a locally seeded demo template.";

    private Users getOrCreateDemoAuthor(DemoAuthor author) {
        return usersRepository.findByEmailIgnoreCase(author.email()).orElseGet(() -> {
            Users u = new Users();
            u.setEmail(author.email());
            u.setDisplayName(author.name());
            u.setTitle(author.title());
            u.setInstitution(author.institution());
            return usersRepository.save(u);
        });
    }

    private void seedTemplate(
            String name, int type, String category, String description,
            DemoAuthor author, String extraText, int viewCount, int usageCount) {
        try {
            Users owner = getOrCreateDemoAuthor(author);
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

        } catch (Exception e) {
            LOGGER.severe("Failed to seed template: " + name + ", error: " + e.getMessage());
        }
    }
}

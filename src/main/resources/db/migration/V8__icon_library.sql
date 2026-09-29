-- Icon Library. See scisketch-server/README.md "8. Icon Library" for the narrative and
-- ER diagram this mirrors exactly. Reference taxonomy (14 categories, 60
-- subcategories) is from SciSketch_Taxonomy_v1.docx §2 -- subcategory slugs are
-- derived here (lowercase, "&"/hyphens/parens folded to underscores) since the doc
-- never defines them, only display names. files ||--|| icons: one file backs exactly
-- one published icon (see V3__storage.sql).

CREATE TABLE icon_categories (
    slug character varying(50) NOT NULL PRIMARY KEY,
    name character varying(255) NOT NULL,
    sort_order integer NOT NULL
);

CREATE TABLE icon_subcategories (
    id character varying(36) NOT NULL PRIMARY KEY,
    category_slug character varying(50) NOT NULL REFERENCES icon_categories(slug),
    slug character varying(50) NOT NULL,
    name character varying(255) NOT NULL,
    sort_order integer NOT NULL,
    CONSTRAINT uk_icon_subcategory_category_slug UNIQUE (category_slug, slug)
);

INSERT INTO icon_categories (slug, name, sort_order) VALUES
('molecular', 'Molecular Biology', 1),
('cell', 'Cell Biology', 2),
('protein', 'Proteins & Biochemistry', 3),
('microbio', 'Microbiology & Pathogens', 4),
('immuno', 'Immunology', 5),
('anatomy', 'Human Anatomy & Physiology', 6),
('cancer', 'Cancer Biology', 7),
('drug', 'Drug Discovery & Delivery', 8),
('clinical', 'Clinical & Translational', 9),
('lab', 'Lab Techniques & Equipment', 10),
('models', 'Cell & Tissue Models', 11),
('advanced', 'Advanced Techniques', 12),
('plant', 'Plant Biology', 13),
('diagram', 'Diagram Elements', 14);

INSERT INTO icon_subcategories (id, category_slug, slug, name, sort_order) VALUES
('d15fe981-806a-42bd-a9cc-a323bd234313', 'molecular', 'nucleic_acids', 'Nucleic Acids', 1),
('7b9557ad-d574-41d0-b486-5c4bdb1614df', 'molecular', 'gene_regulation', 'Gene Regulation', 2),
('4ce9371e-409c-49e1-b626-61985bde08d2', 'molecular', 'epigenetics', 'Epigenetics', 3),
('187fbef0-3851-48f4-a18f-774687084630', 'molecular', 'genome_editing', 'Genome Editing', 4),
('3c8d1154-638d-4454-965e-642dde877f3b', 'cell', 'organelles', 'Organelles', 1),
('b06b43e2-e98b-4b1b-9114-b3fddb33e86c', 'cell', 'cell_membranes', 'Cell Membranes', 2),
('0d252e91-2948-465a-8dcd-608536fe81dc', 'cell', 'cytoskeleton_ecm', 'Cytoskeleton & ECM', 3),
('d5d4391a-39e1-4023-9995-110350bedf9a', 'cell', 'cell_cycle_division', 'Cell Cycle & Division', 4),
('790d7fca-646c-4dc9-8cab-f508c1c70285', 'cell', 'cell_death', 'Cell Death', 5),
('10a4a718-ea0a-48ba-ab8d-3928e8dc9c99', 'cell', 'cell_types', 'Cell Types', 6),
('b99ec07d-b689-48a5-ac15-2e9b9f2d2598', 'protein', 'protein_structure', 'Protein Structure', 1),
('529ad5b4-a6cf-488c-8cfe-f03957516d71', 'protein', 'enzymes', 'Enzymes', 2),
('3fd8bca9-adf9-4f3a-be1c-01ca0945ed26', 'protein', 'receptors_signaling', 'Receptors & Signaling', 3),
('5f673e63-1431-4027-972e-76665e878035', 'protein', 'antibodies', 'Antibodies', 4),
('6c67c6b5-0c96-4c0c-9ce9-d08ba8b41de1', 'protein', 'metabolic_pathways', 'Metabolic Pathways', 5),
('98dd9a1c-8d8e-4985-8823-e49de2eed0f4', 'protein', 'lipids_carbohydrates', 'Lipids & Carbohydrates', 6),
('10788c9e-24e9-4cbe-84bc-9ea03d1cead2', 'microbio', 'bacteria', 'Bacteria', 1),
('82cc2ff0-6242-463f-b5f1-4ab1f2f3236c', 'microbio', 'viruses', 'Viruses', 2),
('acf8cf58-ae5c-43a7-a9d5-91db2a787ef2', 'microbio', 'fungi_parasites', 'Fungi & Parasites', 3),
('8eeb326c-81dd-4176-a5ca-ac89036e91e9', 'microbio', 'host_pathogen_interactions', 'Host-Pathogen Interactions', 4),
('64891539-e423-46f4-882c-7dd816c01993', 'immuno', 'immune_cells', 'Immune Cells', 1),
('50095dcd-4ae4-45b9-b751-2d7ff7dd3bb0', 'immuno', 'cytokines_chemokines', 'Cytokines & Chemokines', 2),
('8134cea4-4080-4cac-a890-27ac7a7bae1b', 'immuno', 'complement_innate', 'Complement & Innate', 3),
('4e1be21b-03e4-4db8-bbd0-f76662884920', 'immuno', 'adaptive_immunity', 'Adaptive Immunity', 4),
('32cf257a-fc4b-4566-896d-4cc68301a62b', 'immuno', 'immune_checkpoints', 'Immune Checkpoints', 5),
('eb39f6b8-d50d-4414-bacc-4b26163710c2', 'anatomy', 'organs_systems', 'Organs & Systems', 1),
('5d3bc0fe-32d4-4a5e-96b1-e6009271a481', 'anatomy', 'cardiovascular', 'Cardiovascular', 2),
('f3cb6d27-d569-4851-823f-ff1539c41ba2', 'anatomy', 'nervous_system', 'Nervous System', 3),
('0f64f477-02df-46f3-afcb-e2ae3a8fc6a7', 'anatomy', 'blood_lymphatics', 'Blood & Lymphatics', 4),
('0d102018-1b9b-4da6-886c-147041a630cf', 'anatomy', 'skeletal_muscular', 'Skeletal & Muscular', 5),
('83c307d7-b674-4634-9390-c6adb783423e', 'cancer', 'tumor_microenvironment', 'Tumor Microenvironment', 1),
('4e10d4d0-ab65-4c06-a1c5-ddb1b4820790', 'cancer', 'cancer_mechanisms', 'Cancer Mechanisms', 2),
('6ea867a5-2a43-4793-a760-6e58c0496264', 'cancer', 'metastasis', 'Metastasis', 3),
('b41f8710-de03-408d-a50c-9a4cf19799b4', 'cancer', 'therapeutic_targets', 'Therapeutic Targets', 4),
('c1c22d10-935f-4172-ab56-22f84f3b22a5', 'drug', 'drug_molecules', 'Drug Molecules', 1),
('3157040b-088f-4c02-b567-87fcb5aa7659', 'drug', 'delivery_systems', 'Delivery Systems', 2),
('d49990e5-151c-4474-a9a1-21fa75c4d2e8', 'drug', 'pharmacokinetics_adme', 'Pharmacokinetics (ADME)', 3),
('9060f537-595d-49b1-9aca-8edf7a304fbd', 'drug', 'drug_target_interaction', 'Drug-Target Interaction', 4),
('f847545c-7b4c-473d-a42a-cbcccebd4289', 'clinical', 'patient_human_figures', 'Patient & Human Figures', 1),
('24ba822a-dce1-4b9e-a0e1-21fb28130816', 'clinical', 'biosamples_tissue', 'Biosamples & Tissue', 2),
('fdaf24cb-d7a5-4b9e-aeee-255132492bc6', 'clinical', 'clinical_procedures', 'Clinical Procedures', 3),
('118f1cdf-88ef-409a-ba0e-845ea84aa177', 'lab', 'instruments_machines', 'Instruments & Machines', 1),
('b84901d4-cb1a-485f-bd32-11ef614e9840', 'lab', 'glassware_consumables', 'Glassware & Consumables', 2),
('5bf4df7f-b6a9-4ac7-98bc-de898db1c4b8', 'lab', 'assay_systems', 'Assay Systems', 3),
('0b220a94-3276-4f1c-ae3e-38ccc4ab5640', 'lab', 'imaging_microscopy', 'Imaging & Microscopy', 4),
('7118989d-d683-4c1a-be68-ad2edcec9822', 'models', 'cell_culture', 'Cell Culture', 1),
('5232a9fc-befc-4164-9e27-da01e9cedac3', 'models', 'organoids_3d_models', 'Organoids & 3D Models', 2),
('1d67e24e-a387-473c-ae5b-376d2bb5d2ad', 'models', 'stem_cells', 'Stem Cells', 3),
('7d5539a6-dea8-458a-a7bf-48394f89125d', 'models', 'animal_models', 'Animal Models', 4),
('5ef8f7de-fd8a-4c1f-a6bd-bc8592183651', 'advanced', 'genomics_sequencing', 'Genomics & Sequencing', 1),
('717da3ea-a28e-4891-a9c4-b6606634b013', 'advanced', 'single_cell_spatial', 'Single-Cell & Spatial', 2),
('bb8e61ac-c20d-4bae-9a38-8370d81f7a8e', 'advanced', 'synthetic_biology', 'Synthetic Biology', 3),
('b5d30705-b733-4023-a6bd-fe853741149a', 'advanced', 'organs_on_chip', 'Organs-on-Chip', 4),
('580a40c8-1c50-41e9-ad54-60b7a8c4da44', 'plant', 'plant_anatomy', 'Plant Anatomy', 1),
('cc01497b-11cd-416c-bd7e-f67aaaf0984d', 'plant', 'plant_cells_organelles', 'Plant Cells & Organelles', 2),
('95a6be41-7779-430e-b383-3090f3d71490', 'plant', 'plant_physiology', 'Plant Physiology', 3),
('e5b1ecdc-9d5b-4b66-9f40-7b7ba664af18', 'diagram', 'arrows_connectors', 'Arrows & Connectors', 1),
('ea8d1fb0-3573-48ba-9306-85c26db2a4e1', 'diagram', 'labels_callouts', 'Labels & Callouts', 2),
('e663c038-c4b7-41fa-864e-1e420eac099f', 'diagram', 'symbols_notation', 'Symbols & Notation', 3),
('1019e8fb-9d17-4274-b69f-2cc9d61fad15', 'diagram', 'graph_elements', 'Graph Elements', 4);

-- An icon becomes a real row instead of an encoded S3 key: name and category live in
-- columns, the S3 key is opaque (icons/<uuid>.<ext>).
CREATE TABLE icons (
    id character varying(36) NOT NULL PRIMARY KEY,
    file_id character varying(36) NOT NULL UNIQUE REFERENCES files(id) ON DELETE CASCADE,
    asset_slug character varying(80) NOT NULL,
    category_slug character varying(50) NOT NULL REFERENCES icon_categories(slug),
    subcategory_slug character varying(50),
    variant character varying(80),
    canonical_name character varying(255) NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL,
    CONSTRAINT fk_icons_subcategory FOREIGN KEY (category_slug, subcategory_slug)
        REFERENCES icon_subcategories(category_slug, slug)
);

CREATE TABLE icon_tags (
    id character varying(36) NOT NULL PRIMARY KEY,
    icon_id character varying(36) NOT NULL REFERENCES icons(id) ON DELETE CASCADE,
    category_slug character varying(50) NOT NULL REFERENCES icon_categories(slug),
    subcategory_slug character varying(50),
    CONSTRAINT fk_icon_tags_subcategory FOREIGN KEY (category_slug, subcategory_slug)
        REFERENCES icon_subcategories(category_slug, slug)
);

-- Indexes named parts at publish time, so a part is searchable/placeable without
-- knowing which icon it lives inside. Rows are derived from the published artifact and
-- regenerated wholesale on every republish, so they cannot drift from the artwork.
CREATE TABLE icon_parts (
    id character varying(36) NOT NULL PRIMARY KEY,
    icon_id character varying(36) NOT NULL REFERENCES icons(id) ON DELETE CASCADE,
    node_id character varying(120) NOT NULL, -- target SVG node id
    part_slug character varying(80) NOT NULL,
    part_name character varying(120) NOT NULL,
    sort_order integer NOT NULL,
    CONSTRAINT uq_icon_parts_icon_node UNIQUE (icon_id, node_id)
);
CREATE INDEX idx_icon_parts_icon ON icon_parts(icon_id);

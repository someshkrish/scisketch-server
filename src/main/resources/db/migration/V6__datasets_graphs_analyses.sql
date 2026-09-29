-- Datasets, Graphs & Analyses. See scisketch-server/README.md "6. Datasets, Graphs &
-- Analyses" for the narrative and ER diagram this mirrors exactly.
--
-- Filtering is client-side before rows go to scisketch-utils for plotting (root
-- CLAUDE.md convention #2). Filtered graph configs create SubData X children under a
-- dataset (convention #3) -- graphs.sub_dataset_id records which sub-dataset (if any) a
-- chart was built from. graphs -> graph_configs -> graph_style_overrides is a chain of
-- three tables sharing one primary key (graph_id), each a strict 1:1 extension of the
-- previous.

CREATE TABLE datasets (
    id character varying(36) NOT NULL PRIMARY KEY,
    name character varying(255) NOT NULL,
    file_id character varying(36) NOT NULL REFERENCES files(id),
    project_id character varying(36), -- logical grouping id, not a DB FK
    table_format character varying(50),
    owner_user_id character varying(36) NOT NULL REFERENCES users(id),
    org_id character varying(36) REFERENCES organizations(id),
    created_at timestamp(6) without time zone NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL
);

CREATE TABLE sub_datasets (
    id character varying(36) NOT NULL PRIMARY KEY,
    dataset_id character varying(36) NOT NULL REFERENCES datasets(id),
    name character varying(255) NOT NULL,
    file_id character varying(36) NOT NULL REFERENCES files(id),
    table_format character varying(50),
    is_internal boolean NOT NULL,
    org_id character varying(36) REFERENCES organizations(id),
    created_at timestamp(6) without time zone NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL
);

CREATE TABLE sheet_column_types (
    id character varying(36) NOT NULL PRIMARY KEY,
    sheet_id character varying(36) NOT NULL, -- logical sheet grouping id, not a DB FK
    column_name character varying(255) NOT NULL,
    column_type character varying(50) NOT NULL
);

CREATE TABLE graphs (
    id character varying(36) NOT NULL PRIMARY KEY,
    name character varying(255) NOT NULL,
    type character varying(50) NOT NULL, -- chart kind, e.g. bar/line/scatter
    dataset_id character varying(36) NOT NULL REFERENCES datasets(id),
    sub_dataset_id character varying(36) REFERENCES sub_datasets(id),
    image_file_id character varying(36) REFERENCES files(id),
    org_id character varying(36) REFERENCES organizations(id),
    created_at timestamp(6) without time zone NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL
);

CREATE TABLE graph_configs (
    graph_id character varying(36) NOT NULL PRIMARY KEY REFERENCES graphs(id),
    x_axis character varying(255),
    y_axes text,
    value character varying(255),
    "grouping" character varying(255),
    category character varying(255),
    data_layout character varying(50)
);

CREATE TABLE graph_filters (
    id character varying(36) NOT NULL PRIMARY KEY,
    graph_id character varying(36) NOT NULL REFERENCES graphs(id),
    column_name character varying(255) NOT NULL,
    operator character varying(50) NOT NULL,
    filter_value text
);

CREATE TABLE graph_style_overrides (
    graph_id character varying(36) NOT NULL PRIMARY KEY REFERENCES graph_configs(graph_id),
    title character varying(255),
    x_label character varying(255),
    y_label character varying(255),
    category_label character varying(255),
    value_label character varying(255),
    title_font_size integer,
    title_font_weight character varying(50),
    axis_font_size integer,
    axis_font_weight character varying(50),
    tick_font_size integer,
    font_family character varying(100),
    font_style character varying(50),
    selected_palette character varying(100),
    colors text,
    bg_color character varying(50),
    grid_color character varying(50),
    text_color character varying(50),
    show_grid boolean,
    legend_position character varying(50)
);

CREATE TABLE analyses (
    id character varying(36) NOT NULL PRIMARY KEY,
    name character varying(255) NOT NULL,
    analysis_type character varying(100) NOT NULL,
    dataset_id character varying(36) NOT NULL REFERENCES datasets(id),
    source_cols text,
    params text,
    report text,
    graph text,
    created_at timestamp(6) without time zone NOT NULL
);

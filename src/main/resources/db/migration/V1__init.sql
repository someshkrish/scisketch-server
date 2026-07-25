--
-- PostgreSQL database dump
--


-- Dumped from database version 17.6
-- Dumped by pg_dump version 17.6

SET statement_timeout = 0;
SET lock_timeout = 0;
SET idle_in_transaction_session_timeout = 0;
SET transaction_timeout = 0;
SET client_encoding = 'UTF8';
SET standard_conforming_strings = on;
SELECT pg_catalog.set_config('search_path', '', false);
SET check_function_bodies = false;
SET xmloption = content;
SET client_min_messages = warning;
SET row_security = off;

--
-- Name: public; Type: SCHEMA; Schema: -; Owner: -
--



SET default_tablespace = '';

SET default_table_access_method = heap;

--
-- Name: analyses; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.analyses (
    id character varying(36) NOT NULL,
    analysis_type character varying(100) NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    graph text,
    name character varying(255) NOT NULL,
    params text,
    report text,
    source_cols text,
    dataset_id character varying(36) NOT NULL
);


--
-- Name: datasets; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.datasets (
    id character varying(36) NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    name character varying(255) NOT NULL,
    project_id character varying(36),
    table_format character varying(50),
    updated_at timestamp(6) without time zone NOT NULL,
    file_id character varying(36) NOT NULL,
    owner_user_id character varying(36) NOT NULL
);


--
-- Name: export_jobs; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.export_jobs (
    id character varying(36) NOT NULL,
    color_space character varying(50),
    completed_at timestamp(6) without time zone,
    content_type character varying(100),
    created_at timestamp(6) without time zone NOT NULL,
    export_dpi integer,
    error_message character varying(2000),
    file_url character varying(1000),
    format character varying(10) NOT NULL,
    img_format character varying(10),
    pdf_quality double precision,
    result_filename character varying(255),
    started_at timestamp(6) without time zone,
    status character varying(50) NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL,
    result_file_id character varying(36),
    sketch_id character varying(36) NOT NULL,
    user_id character varying(36) NOT NULL
);


--
-- Name: files; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.files (
    id character varying(36) NOT NULL,
    bucket character varying(100) NOT NULL,
    category character varying(30) NOT NULL,
    content_type character varying(100),
    created_at timestamp(6) without time zone NOT NULL,
    is_public boolean NOT NULL,
    path character varying(1000) NOT NULL,
    size_mb double precision NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL,
    user_id character varying(36) NOT NULL,
    CONSTRAINT files_category_check CHECK (((category)::text = ANY ((ARRAY['SKETCH'::character varying, 'DATASET'::character varying, 'GRAPH'::character varying, 'PROTEIN'::character varying, 'PUBLISHED_TEMPLATE'::character varying, 'UPLOAD'::character varying, 'EXPORT'::character varying])::text[])))
);


--
-- Name: folders; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.folders (
    id character varying(36) NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    name character varying(255) NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL,
    owner_user_id character varying(36) NOT NULL
);


--
-- Name: graph_configs; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.graph_configs (
    graph_id character varying(36) NOT NULL,
    category character varying(255),
    data_layout character varying(50),
    "grouping" character varying(255),
    value character varying(255),
    x_axis character varying(255),
    y_axes text
);


--
-- Name: graph_filters; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.graph_filters (
    id character varying(36) NOT NULL,
    column_name character varying(255) NOT NULL,
    filter_value text,
    operator character varying(50) NOT NULL,
    graph_id character varying(36) NOT NULL
);


--
-- Name: graph_style_overrides; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.graph_style_overrides (
    graph_id character varying(36) NOT NULL,
    axis_font_size integer,
    axis_font_weight character varying(50),
    bg_color character varying(50),
    category_label character varying(255),
    colors text,
    font_family character varying(100),
    font_style character varying(50),
    grid_color character varying(50),
    legend_position character varying(50),
    selected_palette character varying(100),
    show_grid boolean,
    text_color character varying(50),
    tick_font_size integer,
    title character varying(255),
    title_font_size integer,
    title_font_weight character varying(50),
    value_label character varying(255),
    x_label character varying(255),
    y_label character varying(255)
);


--
-- Name: graphs; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.graphs (
    id character varying(36) NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    name character varying(255) NOT NULL,
    type character varying(50) NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL,
    dataset_id character varying(36) NOT NULL,
    image_file_id character varying(36),
    sub_dataset_id character varying(36)
);


--
-- Name: password_credentials; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.password_credentials (
    user_id character varying(36) NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    password_hash character varying(120) NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL
);


--
-- Name: protein_recent; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.protein_recent (
    id character varying(36) NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    pdb_description character varying(2000),
    pdb_id character varying(255) NOT NULL,
    source_type character varying(255) NOT NULL,
    status character varying(255) NOT NULL,
    style_metadata character varying(2000),
    title character varying(500),
    updated_at timestamp(6) without time zone,
    icon_file_id character varying(36),
    original_image_file_id character varying(36) NOT NULL,
    pdb_file_file_id character varying(36),
    thumbnail_file_id character varying(36),
    user_id character varying(36) NOT NULL,
    CONSTRAINT protein_recent_source_type_check CHECK (((source_type)::text = ANY ((ARRAY['PDB_SEARCH'::character varying, 'FILE_UPLOAD'::character varying])::text[]))),
    CONSTRAINT protein_recent_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'PROCESSING'::character varying, 'COMPLETED'::character varying, 'FAILED'::character varying])::text[])))
);


--
-- Name: published_sketch_meta; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.published_sketch_meta (
    id character varying(36) NOT NULL,
    acknowledgements text,
    description text,
    references_text text,
    published_sketch_id character varying(36) NOT NULL
);


--
-- Name: published_sketch_metrics; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.published_sketch_metrics (
    id character varying(36) NOT NULL,
    like_count integer NOT NULL,
    usage_count integer NOT NULL,
    view_count integer NOT NULL,
    published_sketch_id character varying(36) NOT NULL
);


--
-- Name: published_sketches; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.published_sketches (
    id character varying(36) NOT NULL,
    category character varying(100),
    created_at timestamp(6) without time zone NOT NULL,
    name character varying(255) NOT NULL,
    type integer NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL,
    demo_file_id character varying(36),
    sketch_id character varying(36) NOT NULL,
    sketch_file_id character varying(36),
    thumbnail_file_id character varying(36)
);


--
-- Name: sheet_column_types; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sheet_column_types (
    id character varying(36) NOT NULL,
    column_name character varying(255) NOT NULL,
    column_type character varying(50) NOT NULL,
    sheet_id character varying(36) NOT NULL
);


--
-- Name: sketch_meta; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sketch_meta (
    meta_id character varying(36) NOT NULL,
    slide_id character varying(255) NOT NULL,
    slide_name character varying(255) NOT NULL,
    sketch_id character varying(36) NOT NULL
);


--
-- Name: sketches; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sketches (
    id character varying(36) NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    description character varying(2000),
    name character varying(255) NOT NULL,
    type integer NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL,
    file_id character varying(36),
    folder_id character varying(36),
    owner_user_id character varying(36) NOT NULL,
    thumbnail_file_id character varying(36)
);


--
-- Name: sub_datasets; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sub_datasets (
    id character varying(36) NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    is_internal boolean NOT NULL,
    name character varying(255) NOT NULL,
    table_format character varying(50),
    updated_at timestamp(6) without time zone NOT NULL,
    dataset_id character varying(36) NOT NULL,
    file_id character varying(36) NOT NULL
);


--
-- Name: user_identities; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.user_identities (
    id character varying(36) NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    last_login_at timestamp(6) without time zone,
    provider character varying(20) NOT NULL,
    provider_email character varying(320),
    provider_user_id character varying(255) NOT NULL,
    updated_at timestamp(6) without time zone NOT NULL,
    user_id character varying(36) NOT NULL,
    CONSTRAINT user_identities_provider_check CHECK (((provider)::text = ANY ((ARRAY['MANUAL'::character varying, 'GOOGLE'::character varying, 'MICROSOFT'::character varying])::text[])))
);


--
-- Name: user_published_sketches_mapping; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.user_published_sketches_mapping (
    id character varying(36) NOT NULL,
    published_sketch_id character varying(36) NOT NULL,
    sketch_id character varying(36) NOT NULL,
    user_id character varying(36) NOT NULL
);


--
-- Name: users; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.users (
    id character varying(36) NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    display_name character varying(120) NOT NULL,
    email character varying(320) NOT NULL,
    institution character varying(255),
    last_login_at timestamp(6) without time zone,
    profile_image_url character varying(255),
    session_version integer NOT NULL,
    title character varying(255),
    updated_at timestamp(6) without time zone NOT NULL
);


--
-- Name: analyses analyses_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.analyses
    ADD CONSTRAINT analyses_pkey PRIMARY KEY (id);


--
-- Name: datasets datasets_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.datasets
    ADD CONSTRAINT datasets_pkey PRIMARY KEY (id);


--
-- Name: export_jobs export_jobs_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.export_jobs
    ADD CONSTRAINT export_jobs_pkey PRIMARY KEY (id);


--
-- Name: files files_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.files
    ADD CONSTRAINT files_pkey PRIMARY KEY (id);


--
-- Name: folders folders_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.folders
    ADD CONSTRAINT folders_pkey PRIMARY KEY (id);


--
-- Name: graph_configs graph_configs_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.graph_configs
    ADD CONSTRAINT graph_configs_pkey PRIMARY KEY (graph_id);


--
-- Name: graph_filters graph_filters_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.graph_filters
    ADD CONSTRAINT graph_filters_pkey PRIMARY KEY (id);


--
-- Name: graph_style_overrides graph_style_overrides_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.graph_style_overrides
    ADD CONSTRAINT graph_style_overrides_pkey PRIMARY KEY (graph_id);


--
-- Name: graphs graphs_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.graphs
    ADD CONSTRAINT graphs_pkey PRIMARY KEY (id);


--
-- Name: password_credentials password_credentials_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.password_credentials
    ADD CONSTRAINT password_credentials_pkey PRIMARY KEY (user_id);


--
-- Name: protein_recent protein_recent_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.protein_recent
    ADD CONSTRAINT protein_recent_pkey PRIMARY KEY (id);


--
-- Name: published_sketch_meta published_sketch_meta_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.published_sketch_meta
    ADD CONSTRAINT published_sketch_meta_pkey PRIMARY KEY (id);


--
-- Name: published_sketch_metrics published_sketch_metrics_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.published_sketch_metrics
    ADD CONSTRAINT published_sketch_metrics_pkey PRIMARY KEY (id);


--
-- Name: published_sketches published_sketches_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.published_sketches
    ADD CONSTRAINT published_sketches_pkey PRIMARY KEY (id);


--
-- Name: sheet_column_types sheet_column_types_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sheet_column_types
    ADD CONSTRAINT sheet_column_types_pkey PRIMARY KEY (id);


--
-- Name: sketch_meta sketch_meta_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sketch_meta
    ADD CONSTRAINT sketch_meta_pkey PRIMARY KEY (meta_id);


--
-- Name: sketches sketches_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sketches
    ADD CONSTRAINT sketches_pkey PRIMARY KEY (id);


--
-- Name: sub_datasets sub_datasets_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sub_datasets
    ADD CONSTRAINT sub_datasets_pkey PRIMARY KEY (id);


--
-- Name: published_sketch_metrics uk50dlbvdf2tcdeo1fkay54aqs2; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.published_sketch_metrics
    ADD CONSTRAINT uk50dlbvdf2tcdeo1fkay54aqs2 UNIQUE (published_sketch_id);


--
-- Name: user_identities uk_user_identities_provider_subject; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.user_identities
    ADD CONSTRAINT uk_user_identities_provider_subject UNIQUE (provider, provider_user_id);


--
-- Name: users uk_users_email; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.users
    ADD CONSTRAINT uk_users_email UNIQUE (email);


--
-- Name: published_sketch_meta ukhxnnnx2va220lqck0y2re3c24; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.published_sketch_meta
    ADD CONSTRAINT ukhxnnnx2va220lqck0y2re3c24 UNIQUE (published_sketch_id);


--
-- Name: user_identities user_identities_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.user_identities
    ADD CONSTRAINT user_identities_pkey PRIMARY KEY (id);


--
-- Name: user_published_sketches_mapping user_published_sketches_mapping_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.user_published_sketches_mapping
    ADD CONSTRAINT user_published_sketches_mapping_pkey PRIMARY KEY (id);


--
-- Name: users users_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.users
    ADD CONSTRAINT users_pkey PRIMARY KEY (id);


--
-- Name: folders fk2lik0n2rhyxjslqohi9jetxrn; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.folders
    ADD CONSTRAINT fk2lik0n2rhyxjslqohi9jetxrn FOREIGN KEY (owner_user_id) REFERENCES public.users(id);


--
-- Name: sketches fk4t314e7rgg6pd227ogfaivjfr; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sketches
    ADD CONSTRAINT fk4t314e7rgg6pd227ogfaivjfr FOREIGN KEY (owner_user_id) REFERENCES public.users(id);


--
-- Name: user_published_sketches_mapping fk50l89b2jgx36l54l6kwggwbxn; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.user_published_sketches_mapping
    ADD CONSTRAINT fk50l89b2jgx36l54l6kwggwbxn FOREIGN KEY (user_id) REFERENCES public.users(id);


--
-- Name: published_sketch_metrics fk5fp4cr4fe53ewldos024w0srm; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.published_sketch_metrics
    ADD CONSTRAINT fk5fp4cr4fe53ewldos024w0srm FOREIGN KEY (published_sketch_id) REFERENCES public.published_sketches(id);


--
-- Name: graphs fk6sqshyt1t7iluhwbiq13eumed; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.graphs
    ADD CONSTRAINT fk6sqshyt1t7iluhwbiq13eumed FOREIGN KEY (dataset_id) REFERENCES public.datasets(id);


--
-- Name: graph_configs fk749aglmmoi53wk8dng3qu11mx; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.graph_configs
    ADD CONSTRAINT fk749aglmmoi53wk8dng3qu11mx FOREIGN KEY (graph_id) REFERENCES public.graphs(id);


--
-- Name: sub_datasets fk7ws28ci7ppm8aluyyp50bayd1; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sub_datasets
    ADD CONSTRAINT fk7ws28ci7ppm8aluyyp50bayd1 FOREIGN KEY (dataset_id) REFERENCES public.datasets(id);


--
-- Name: sketches fk8cx3yrqwe4ux0pvxw1mod2e58; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sketches
    ADD CONSTRAINT fk8cx3yrqwe4ux0pvxw1mod2e58 FOREIGN KEY (file_id) REFERENCES public.files(id);


--
-- Name: protein_recent fk8imdxpo5236y2tyr3u5nhfmsg; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.protein_recent
    ADD CONSTRAINT fk8imdxpo5236y2tyr3u5nhfmsg FOREIGN KEY (thumbnail_file_id) REFERENCES public.files(id);


--
-- Name: analyses fk8n8lc9uxcqcdojyy46uhyuukl; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.analyses
    ADD CONSTRAINT fk8n8lc9uxcqcdojyy46uhyuukl FOREIGN KEY (dataset_id) REFERENCES public.datasets(id);


--
-- Name: datasets fk9lsnclils7yav3ivfw27idph4; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.datasets
    ADD CONSTRAINT fk9lsnclils7yav3ivfw27idph4 FOREIGN KEY (file_id) REFERENCES public.files(id);


--
-- Name: graphs fkae22jvhfer81m5l5t2euyktsk; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.graphs
    ADD CONSTRAINT fkae22jvhfer81m5l5t2euyktsk FOREIGN KEY (sub_dataset_id) REFERENCES public.sub_datasets(id);


--
-- Name: protein_recent fkao7nxhkummfndvw8vga7c4bpn; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.protein_recent
    ADD CONSTRAINT fkao7nxhkummfndvw8vga7c4bpn FOREIGN KEY (icon_file_id) REFERENCES public.files(id);


--
-- Name: datasets fkb2vieiayv7v9ajy74qxsrmygi; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.datasets
    ADD CONSTRAINT fkb2vieiayv7v9ajy74qxsrmygi FOREIGN KEY (owner_user_id) REFERENCES public.users(id);


--
-- Name: user_published_sketches_mapping fkc16p32iucq43hlbb5q6f0jks2; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.user_published_sketches_mapping
    ADD CONSTRAINT fkc16p32iucq43hlbb5q6f0jks2 FOREIGN KEY (sketch_id) REFERENCES public.sketches(id);


--
-- Name: export_jobs fkc7ca7q1aypomihiho3tfljdr4; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.export_jobs
    ADD CONSTRAINT fkc7ca7q1aypomihiho3tfljdr4 FOREIGN KEY (user_id) REFERENCES public.users(id);


--
-- Name: protein_recent fkcc4ufm3gfpt0kaxvbcnew6m0k; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.protein_recent
    ADD CONSTRAINT fkcc4ufm3gfpt0kaxvbcnew6m0k FOREIGN KEY (pdb_file_file_id) REFERENCES public.files(id);


--
-- Name: files fkdgr5hx49828s5vhjo1s8q3wdp; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.files
    ADD CONSTRAINT fkdgr5hx49828s5vhjo1s8q3wdp FOREIGN KEY (user_id) REFERENCES public.users(id);


--
-- Name: sub_datasets fke36pniu37gqj715f50xwoyrqf; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sub_datasets
    ADD CONSTRAINT fke36pniu37gqj715f50xwoyrqf FOREIGN KEY (file_id) REFERENCES public.files(id);


--
-- Name: published_sketch_meta fkeooltrx5bu2vwj6kx9dcxn2wl; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.published_sketch_meta
    ADD CONSTRAINT fkeooltrx5bu2vwj6kx9dcxn2wl FOREIGN KEY (published_sketch_id) REFERENCES public.published_sketches(id);


--
-- Name: protein_recent fkf4wvce88sfesl7w1vyqi3rrtl; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.protein_recent
    ADD CONSTRAINT fkf4wvce88sfesl7w1vyqi3rrtl FOREIGN KEY (user_id) REFERENCES public.users(id);


--
-- Name: graph_style_overrides fkf700hpw09go90kfths4hwcwd7; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.graph_style_overrides
    ADD CONSTRAINT fkf700hpw09go90kfths4hwcwd7 FOREIGN KEY (graph_id) REFERENCES public.graph_configs(graph_id);


--
-- Name: sketch_meta fkhg1rqf7jufytmji5csfp3vbsb; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sketch_meta
    ADD CONSTRAINT fkhg1rqf7jufytmji5csfp3vbsb FOREIGN KEY (sketch_id) REFERENCES public.sketches(id);


--
-- Name: graphs fkhhvh6s13823ffmigmgpumu3fq; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.graphs
    ADD CONSTRAINT fkhhvh6s13823ffmigmgpumu3fq FOREIGN KEY (image_file_id) REFERENCES public.files(id);


--
-- Name: export_jobs fkhjvdac9qvl46d023je18nnwe3; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.export_jobs
    ADD CONSTRAINT fkhjvdac9qvl46d023je18nnwe3 FOREIGN KEY (result_file_id) REFERENCES public.files(id);


--
-- Name: protein_recent fkiemdumow3pio7ggddgqb9ptdr; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.protein_recent
    ADD CONSTRAINT fkiemdumow3pio7ggddgqb9ptdr FOREIGN KEY (original_image_file_id) REFERENCES public.files(id);


--
-- Name: published_sketches fkifovvi6xwdor4axya0g2ukab7; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.published_sketches
    ADD CONSTRAINT fkifovvi6xwdor4axya0g2ukab7 FOREIGN KEY (sketch_file_id) REFERENCES public.files(id);


--
-- Name: export_jobs fkj7huhi04epgfhxpngcog2xp6; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.export_jobs
    ADD CONSTRAINT fkj7huhi04epgfhxpngcog2xp6 FOREIGN KEY (sketch_id) REFERENCES public.sketches(id);


--
-- Name: graph_filters fkjlufo3htk74afpx75oo90vm0a; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.graph_filters
    ADD CONSTRAINT fkjlufo3htk74afpx75oo90vm0a FOREIGN KEY (graph_id) REFERENCES public.graphs(id);


--
-- Name: user_published_sketches_mapping fkjnfoi6nniq47015nd99ywjqpp; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.user_published_sketches_mapping
    ADD CONSTRAINT fkjnfoi6nniq47015nd99ywjqpp FOREIGN KEY (published_sketch_id) REFERENCES public.published_sketches(id);


--
-- Name: user_identities fkl8i188j5rgpteq6erbt6x1h0m; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.user_identities
    ADD CONSTRAINT fkl8i188j5rgpteq6erbt6x1h0m FOREIGN KEY (user_id) REFERENCES public.users(id);


--
-- Name: published_sketches fklax6k8q9us7vfyydaupoc1uol; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.published_sketches
    ADD CONSTRAINT fklax6k8q9us7vfyydaupoc1uol FOREIGN KEY (demo_file_id) REFERENCES public.files(id);


--
-- Name: password_credentials fklt63nx9keh10yg7d55fjyene; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.password_credentials
    ADD CONSTRAINT fklt63nx9keh10yg7d55fjyene FOREIGN KEY (user_id) REFERENCES public.users(id);


--
-- Name: sketches fkp42hhpexecsu858qn9cql131g; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sketches
    ADD CONSTRAINT fkp42hhpexecsu858qn9cql131g FOREIGN KEY (thumbnail_file_id) REFERENCES public.files(id);


--
-- Name: published_sketches fkpqdubqqou7i60no4u7u1jdexm; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.published_sketches
    ADD CONSTRAINT fkpqdubqqou7i60no4u7u1jdexm FOREIGN KEY (thumbnail_file_id) REFERENCES public.files(id);


--
-- Name: sketches fkqju2he3fox3fg8wdhj324p652; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sketches
    ADD CONSTRAINT fkqju2he3fox3fg8wdhj324p652 FOREIGN KEY (folder_id) REFERENCES public.folders(id);


--
-- Name: published_sketches fksifu9vb2cg6pk9b7xan5cetnw; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.published_sketches
    ADD CONSTRAINT fksifu9vb2cg6pk9b7xan5cetnw FOREIGN KEY (sketch_id) REFERENCES public.sketches(id);


--
-- PostgreSQL database dump complete
--



-- Sequence generators
CREATE SEQUENCE organization_sequence START WITH 1 INCREMENT BY 1;
CREATE SEQUENCE data_space_ranges_sequence START WITH 1 INCREMENT BY 1;
CREATE SEQUENCE application_params_sequence START WITH 1 INCREMENT BY 1;

-- Table: ApplicationParams
CREATE TABLE application_params (
    id BIGINT PRIMARY KEY DEFAULT nextval('application_params_sequence'),
    param_name VARCHAR(255),
    param_value VARCHAR(255)
);

-- Table: Organizations
CREATE TABLE organizations (
    org_id BIGINT PRIMARY KEY DEFAULT nextval('organization_sequence'),
    user_name VARCHAR(255),
    email_id VARCHAR(255),
    created_at BIGINT
);

-- Table: DataSpaceRanges
CREATE TABLE data_space_ranges (
    id BIGINT PRIMARY KEY DEFAULT nextval('data_space_ranges_sequence'),
    space_start_id BIGINT NOT NULL,
    space_end_id BIGINT NOT NULL,
    current_id BIGINT NOT NULL,
    active BOOLEAN NOT NULL,
    org_id BIGINT NOT NULL,
    CONSTRAINT fk_dataspace_org FOREIGN KEY (org_id) REFERENCES Organizations(org_id)
);

-- Table: Illustrations
CREATE TABLE illustrations (
    id BIGINT PRIMARY KEY,
    description VARCHAR(255),
    name VARCHAR(255),
    s3_id VARCHAR(255)
);

-- Table: user
CREATE TABLE users (
     id BIGINT PRIMARY KEY,
     user_name VARCHAR(255),
     user_mail VARCHAR(255),
     role VARCHAR(255)
);

INSERT INTO application_params (id, param_name, param_value)
VALUES (1, 'lastSpaceEnd', '9999999');
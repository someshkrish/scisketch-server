CREATE TABLE protein_recent (
    id VARCHAR(255) PRIMARY KEY,
    pdb_id VARCHAR(255) NOT NULL,
    original_image_key TEXT NOT NULL,
    thumbnail_key TEXT,
    icon_key TEXT,
    status VARCHAR(50) NOT NULL,
    user_id VARCHAR(255) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP,
    CONSTRAINT fk_protein_recent_user FOREIGN KEY (user_id) REFERENCES users(id)
);

CREATE INDEX idx_protein_recent_user_id ON protein_recent(user_id);
CREATE INDEX idx_protein_recent_created_at ON protein_recent(created_at DESC);

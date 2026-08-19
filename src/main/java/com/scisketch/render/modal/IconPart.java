package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.util.UUID;

/**
 * Phase 11g -- a named, publishable part inside an icon (marked in 11f via
 * {@code node.properties.isPart} on a symbol master's group node). One row
 * per part; rows are derived from the published artifact and wholly
 * replaced on every republish (see AdminIconController.replace()), so they
 * cannot drift from the artwork. Identity is (icon, node), not the slug --
 * two groups may legitimately share a name inside one icon and both index.
 */
@Entity
@Table(name = "icon_parts")
public class IconPart {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "icon_id", nullable = false)
    private Icon icon;

    @Column(name = "node_id", nullable = false, length = 120)
    private String nodeId;

    @Column(name = "part_slug", nullable = false, length = 80)
    private String partSlug;

    @Column(name = "part_name", nullable = false, length = 120)
    private String partName;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    public IconPart() {
    }

    @PrePersist
    protected void onCreate() {
        if (id == null || id.isBlank()) {
            id = UUID.randomUUID().toString();
        }
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public Icon getIcon() {
        return icon;
    }

    public void setIcon(Icon icon) {
        this.icon = icon;
    }

    public String getNodeId() {
        return nodeId;
    }

    public void setNodeId(String nodeId) {
        this.nodeId = nodeId;
    }

    public String getPartSlug() {
        return partSlug;
    }

    public void setPartSlug(String partSlug) {
        this.partSlug = partSlug;
    }

    public String getPartName() {
        return partName;
    }

    public void setPartName(String partName) {
        this.partName = partName;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(int sortOrder) {
        this.sortOrder = sortOrder;
    }
}

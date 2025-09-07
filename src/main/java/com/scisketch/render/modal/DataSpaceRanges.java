package com.scisketch.render.modal;

import jakarta.persistence.*;

@Entity
@Table(name="data_space_ranges")
public class DataSpaceRanges {
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "data_space_ranges_seq")
    @SequenceGenerator(name = "data_space_ranges_seq", sequenceName = "data_space_ranges_sequence", allocationSize = 1)
    private Long id;
    @Column(name="space_start_id")
    private Long spaceStartId;
    @Column(name="space_end_id")
    private Long spaceEndId;
    @Column(name="current_id")
    private Long currentId;
    private Boolean active;
    @ManyToOne
    @JoinColumn(name="org_id")
    private Organizations orgId;

    public DataSpaceRanges(Long id, Long spaceStartId, Long spaceEndId, Long currentId, Boolean active, Organizations orgId) {
        this.id = id;
        this.spaceStartId = spaceStartId;
        this.spaceEndId = spaceEndId;
        this.currentId = currentId;
        this.active = active;
        this.orgId = orgId;
    }

    public DataSpaceRanges() {

    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getSpaceStartId() {
        return spaceStartId;
    }

    public void setSpaceStartId(Long spaceStartId) {
        this.spaceStartId = spaceStartId;
    }

    public Long getSpaceEndId() {
        return spaceEndId;
    }

    public void setSpaceEndId(Long spaceEndId) {
        this.spaceEndId = spaceEndId;
    }

    public Long getCurrentId() {
        return currentId;
    }

    public void setCurrentId(Long currentId) {
        this.currentId = currentId;
    }

    public Boolean getActive() {
        return active;
    }

    public void setActive(Boolean active) {
        this.active = active;
    }

    public Organizations getOrgId() {
        return orgId;
    }

    public void setOrgId(Organizations orgId) {
        this.orgId = orgId;
    }
}

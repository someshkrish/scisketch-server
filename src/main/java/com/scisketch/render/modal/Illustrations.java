package com.scisketch.render.modal;

import com.scisketch.render.persistence.DynamicID;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name="illustrations")
public class Illustrations {
    @Id
    @DynamicID
    private Long id;
    private String description;
    private String name;
    @Column(name="s3_id")
    private String s3Id;

    public Illustrations(Long id, String description, String name, String s3Id) {
        this.id = id;
        this.description = description;
        this.name = name;
        this.s3Id = s3Id;
    }

    public Illustrations() {

    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getS3Id() {
        return s3Id;
    }

    public void setS3Id(String s3Id) {
        this.s3Id = s3Id;
    }
}

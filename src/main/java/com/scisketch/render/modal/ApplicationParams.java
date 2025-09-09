package com.scisketch.render.modal;

import jakarta.persistence.*;

@Entity
@Table(name="application_params")
public class ApplicationParams {
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "application_params_seq")
    @SequenceGenerator(name = "application_params_seq", sequenceName = "application_params_sequence", allocationSize = 1)
    private Long id;
    @Column(name="param_name")
    private String paramName;
    @Column(name="param_value")
    private String paramValue;

    public ApplicationParams(Long id, String paramName, String paramValue) {
        this.id = id;
        this.paramName = paramName;
        this.paramValue = paramValue;
    }

    public ApplicationParams() {

    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getParamName() {
        return paramName;
    }

    public void setParamName(String paramName) {
        this.paramName = paramName;
    }

    public String getParamValue() {
        return paramValue;
    }

    public void setParamValue(String paramValue) {
        this.paramValue = paramValue;
    }
}

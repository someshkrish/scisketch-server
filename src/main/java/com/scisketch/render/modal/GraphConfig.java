package com.scisketch.render.modal;

import jakarta.persistence.*;
import com.fasterxml.jackson.annotation.JsonIgnore;

@Entity
@Table(name = "graph_configs")
public class GraphConfig {

    @Id
    @Column(name = "graph_id", length = 36)
    private String graphId;

    @JsonIgnore
    @OneToOne(fetch = FetchType.LAZY)
    @MapsId
    @JoinColumn(name = "graph_id")
    private Graph graph;

    @Column(name = "x_axis", length = 255)
    private String xAxis;

    @Column(name = "y_axes", columnDefinition = "TEXT")
    private String yAxes; // Store JSON array as string

    @Column(length = 255)
    private String grouping;

    @Column(length = 255)
    private String sample;

    @Column(length = 255)
    private String category;

    @Column(length = 255)
    private String value;

    @Column(name = "data_layout", length = 50)
    private String dataLayout;

    @Column(name = "row_label", length = 255)
    private String rowLabel;

    @Column(name = "data_columns", columnDefinition = "TEXT")
    private String dataColumns; // Store JSON array as string

    @Column(name = "style_overrides", columnDefinition = "TEXT")
    private String styleOverrides; // Store JSON object as string

    @Column(name = "config_overrides", columnDefinition = "TEXT")
    private String configOverrides; // Store JSON object as string

    public GraphConfig() {
    }

    public String getGraphId() {
        return graphId;
    }

    public void setGraphId(String graphId) {
        this.graphId = graphId;
    }

    public Graph getGraph() {
        return graph;
    }

    public void setGraph(Graph graph) {
        this.graph = graph;
    }

    public String getxAxis() {
        return xAxis;
    }

    public void setxAxis(String xAxis) {
        this.xAxis = xAxis;
    }

    public String getyAxes() {
        return yAxes;
    }

    public void setyAxes(String yAxes) {
        this.yAxes = yAxes;
    }

    public String getGrouping() {
        return grouping;
    }

    public void setGrouping(String grouping) {
        this.grouping = grouping;
    }

    public String getSample() {
        return sample;
    }

    public void setSample(String sample) {
        this.sample = sample;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public String getValue() {
        return value;
    }

    public void setValue(String value) {
        this.value = value;
    }

    public String getDataLayout() {
        return dataLayout;
    }

    public void setDataLayout(String dataLayout) {
        this.dataLayout = dataLayout;
    }

    public String getRowLabel() {
        return rowLabel;
    }

    public void setRowLabel(String rowLabel) {
        this.rowLabel = rowLabel;
    }

    public String getDataColumns() {
        return dataColumns;
    }

    public void setDataColumns(String dataColumns) {
        this.dataColumns = dataColumns;
    }

    public String getStyleOverrides() {
        return styleOverrides;
    }

    public void setStyleOverrides(String styleOverrides) {
        this.styleOverrides = styleOverrides;
    }

    public String getConfigOverrides() {
        return configOverrides;
    }

    public void setConfigOverrides(String configOverrides) {
        this.configOverrides = configOverrides;
    }
}

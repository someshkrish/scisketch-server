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
    private String category;

    @Column(length = 255)
    private String value;

    @Column(name = "data_layout", length = 50)
    private String dataLayout;

    @OneToOne(mappedBy = "graphConfig", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private GraphStyleOverride styleOverride;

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

    public GraphStyleOverride getStyleOverride() {
        return styleOverride;
    }

    public void setStyleOverride(GraphStyleOverride styleOverride) {
        this.styleOverride = styleOverride;
    }
}

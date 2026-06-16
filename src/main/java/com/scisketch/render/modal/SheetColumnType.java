package com.scisketch.render.modal;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "sheet_column_types")
public class SheetColumnType {

    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @Column(name = "sheet_id", nullable = false, length = 36)
    private String sheetId;

    @Column(name = "column_name", nullable = false, length = 255)
    private String columnName;

    @Column(name = "column_type", nullable = false, length = 50)
    private String columnType;

    public SheetColumnType() {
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

    public String getSheetId() {
        return sheetId;
    }

    public void setSheetId(String sheetId) {
        this.sheetId = sheetId;
    }

    public String getColumnName() {
        return columnName;
    }

    public void setColumnName(String columnName) {
        this.columnName = columnName;
    }

    public String getColumnType() {
        return columnType;
    }

    public void setColumnType(String columnType) {
        this.columnType = columnType;
    }
}

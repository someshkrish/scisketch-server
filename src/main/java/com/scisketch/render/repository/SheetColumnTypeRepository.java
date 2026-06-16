package com.scisketch.render.repository;

import com.scisketch.render.modal.SheetColumnType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;

@Repository
public interface SheetColumnTypeRepository extends JpaRepository<SheetColumnType, String> {
    List<SheetColumnType> findBySheetId(String sheetId);
    void deleteBySheetId(String sheetId);
}

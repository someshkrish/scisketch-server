package com.scisketch.render.repository;

import com.scisketch.render.modal.Folder;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.Users;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface SketchRepository extends JpaRepository<Sketch, String> {
    List<Sketch> findByOwnerOrderByUpdatedAtDesc(Users owner);
    List<Sketch> findByFolder(Folder folder);

    @Query("SELECT s FROM Sketch s WHERE s.owner = :owner " +
           "AND (:search IS NULL OR :search = '' OR LOWER(s.name) LIKE LOWER(CONCAT('%', :search, '%'))) " +
           "AND (:folderId IS NULL OR :folderId = '' OR s.folder.id = :folderId) " +
           "AND (:filterTypes = false OR " +
           "     (:excludeTypes = true AND s.type NOT IN :types) OR " +
           "     (:excludeTypes = false AND s.type IN :types))")
    Page<Sketch> findSketchesPaged(
            @Param("owner") Users owner,
            @Param("search") String search,
            @Param("folderId") String folderId,
            @Param("filterTypes") boolean filterTypes,
            @Param("excludeTypes") boolean excludeTypes,
            @Param("types") Collection<Integer> types,
            Pageable pageable
    );
}

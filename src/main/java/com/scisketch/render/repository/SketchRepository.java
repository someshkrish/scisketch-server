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
           "AND s.org.id = :orgId " +
           "AND (:search IS NULL OR :search = '' OR LOWER(s.name) LIKE LOWER(CONCAT('%', :search, '%'))) " +
           "AND (:folderId IS NULL OR :folderId = '' OR s.folder.id = :folderId) " +
           "AND (:filterTypes = false OR " +
           "     (:excludeTypes = true AND s.type NOT IN :types) OR " +
           "     (:excludeTypes = false AND s.type IN :types))")
    Page<Sketch> findSketchesPaged(
            @Param("owner") Users owner,
            @Param("orgId") String orgId,
            @Param("search") String search,
            @Param("folderId") String folderId,
            @Param("filterTypes") boolean filterTypes,
            @Param("excludeTypes") boolean excludeTypes,
            @Param("types") Collection<Integer> types,
            Pageable pageable
    );

    /** Same filters as {@link #findSketchesPaged}, minus the owner filter -- used once
     * access to the folder itself has already been checked (AccessControlService), so a
     * folder's contents are visible to anyone with folder access, not just its owner. */
    @Query("SELECT s FROM Sketch s WHERE s.folder.id = :folderId " +
           "AND (:search IS NULL OR :search = '' OR LOWER(s.name) LIKE LOWER(CONCAT('%', :search, '%'))) " +
           "AND (:filterTypes = false OR " +
           "     (:excludeTypes = true AND s.type NOT IN :types) OR " +
           "     (:excludeTypes = false AND s.type IN :types))")
    Page<Sketch> findSketchesInFolderPaged(
            @Param("folderId") String folderId,
            @Param("search") String search,
            @Param("filterTypes") boolean filterTypes,
            @Param("excludeTypes") boolean excludeTypes,
            @Param("types") Collection<Integer> types,
            Pageable pageable
    );

    /** "Shared files": sketches owned by someone else that are either shared directly
     * or reachable through a shared folder (folderIds already includes descendants --
     * see AccessControlService.listSharedWithMe). Both id collections must be non-empty;
     * pass a sentinel that can't match a real id when a caller has none of one kind,
     * since JPQL's IN rejects an empty collection. */
    @Query("SELECT s FROM Sketch s WHERE s.owner.id <> :userId " +
           "AND (s.folder.id IN :folderIds OR s.id IN :sketchIds) " +
           "AND (:search IS NULL OR :search = '' OR LOWER(s.name) LIKE LOWER(CONCAT('%', :search, '%')))")
    Page<Sketch> findSharedWithMe(
            @Param("userId") String userId,
            @Param("folderIds") Collection<String> folderIds,
            @Param("sketchIds") Collection<String> sketchIds,
            @Param("search") String search,
            Pageable pageable
    );

    /** Same as {@link #findSharedWithMe} but only illustrations (type is neither poster 3 nor graph 4,
     * the same rule SketchController.listSketches uses for category=illustration). Backs the poster
     * "From illustration" picker's Shared tab. */
    @Query("SELECT s FROM Sketch s WHERE s.owner.id <> :userId " +
           "AND s.type NOT IN (3, 4) " +
           "AND (s.folder.id IN :folderIds OR s.id IN :sketchIds) " +
           "AND (:search IS NULL OR :search = '' OR LOWER(s.name) LIKE LOWER(CONCAT('%', :search, '%')))")
    Page<Sketch> findSharedIllustrationsWithMe(
            @Param("userId") String userId,
            @Param("folderIds") Collection<String> folderIds,
            @Param("sketchIds") Collection<String> sketchIds,
            @Param("search") String search,
            Pageable pageable
    );

    /** Sketches whose thumbnail is the given file -- FileAccessService: a thumbnail is readable by
     * anyone who can VIEW its sketch (it is in no scene graph, so sketch_file_refs cannot cover it). */
    @Query("SELECT s.id FROM Sketch s WHERE s.thumbnailFile.id = :fileId")
    List<String> findIdsByThumbnailFileId(@Param("fileId") String fileId, Pageable pageable);
}

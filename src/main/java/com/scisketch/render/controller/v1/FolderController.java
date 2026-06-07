package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.Folder;
import com.scisketch.render.modal.FolderDTO;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.FolderRepository;
import com.scisketch.render.repository.SketchRepository;
import com.scisketch.render.repository.UsersRepository;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

@RestController
@RequestMapping("/sketch/v1")
public class FolderController {

    private static final Logger LOGGER = Logger.getLogger(FolderController.class.getName());

    private final FolderRepository folderRepository;
    private final UsersRepository usersRepository;
    private final SketchRepository sketchRepository;

    public FolderController(FolderRepository folderRepository,
                            UsersRepository usersRepository,
                            SketchRepository sketchRepository) {
        this.folderRepository = folderRepository;
        this.usersRepository = usersRepository;
        this.sketchRepository = sketchRepository;
    }

    @GetMapping("/folders")
    public ResponseEntity<?> listFolders(@AuthenticationPrincipal String userId) {
        try {
            Users user = resolveUser(userId);
            List<Folder> folders = folderRepository.findByOwnerOrderByUpdatedAtDesc(user);
            List<FolderDTO> dtos = folders.stream()
                    .map(FolderDTO::from)
                    .toList();
            return ResponseEntity.ok(dtos);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to list folders: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/folders")
    public ResponseEntity<?> createFolder(
            @AuthenticationPrincipal String userId,
            @RequestBody Map<String, String> body) {
        try {
            Users user = resolveUser(userId);
            String name = body.get("name");
            if (name == null || name.isBlank()) {
                return ResponseEntity.badRequest().body(Map.of("error", "Name is required"));
            }

            Folder folder = new Folder();
            folder.setName(name.trim());
            folder.setOwner(user);

            folder = folderRepository.save(folder);
            return ResponseEntity.ok(FolderDTO.from(folder));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to create folder: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @PutMapping("/folders/{id}")
    public ResponseEntity<?> renameFolder(
            @AuthenticationPrincipal String userId,
            @PathVariable String id,
            @RequestBody Map<String, String> body) {
        try {
            Users user = resolveUser(userId);
            Folder folder = resolveFolder(id, user);

            String name = body.get("name");
            if (name == null || name.isBlank()) {
                return ResponseEntity.badRequest().body(Map.of("error", "Name is required"));
            }

            folder.setName(name.trim());
            folder = folderRepository.save(folder);
            return ResponseEntity.ok(FolderDTO.from(folder));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to rename folder: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/folders/{id}")
    public ResponseEntity<?> deleteFolder(
            @AuthenticationPrincipal String userId,
            @PathVariable String id) {
        try {
            Users user = resolveUser(userId);
            Folder folder = resolveFolder(id, user);

            // Move sketches out of the folder first
            List<Sketch> sketches = sketchRepository.findByFolder(folder);
            for (Sketch s : sketches) {
                s.setFolder(null);
            }
            sketchRepository.saveAll(sketches);

            // Delete folder
            folderRepository.delete(folder);
            return ResponseEntity.ok(Map.of("message", "Folder deleted successfully", "id", id));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to delete folder: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    private Users resolveUser(String userId) {
        return usersRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "User not found"));
    }

    private Folder resolveFolder(String id, Users owner) {
        return folderRepository.findById(id)
                .filter(f -> f.getOwner().getId().equals(owner.getId()))
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Folder not found or access denied"));
    }
}

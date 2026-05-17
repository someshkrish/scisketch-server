package com.scisketch.render.service;

import com.scisketch.render.modal.poster.*;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * PosterLayoutService
 *
 * Server-side port of layoutEngine.ts (applySectionInsertion, healLayoutState)
 * and ruleEngine.ts (canDrop, validateSection).
 *
 * All logic is preserved exactly from the TypeScript originals.
 * Pure computation — no DB, no I/O.
 */
@Service
public class PosterLayoutService {

    private static final double EPSILON = 0.001;

    // ═══════════════════════════════════════════════════════════════════════════
    // ruleEngine.ts — canDrop / validateSection
    // ═══════════════════════════════════════════════════════════════════════════

    /**
     * Validates if a specific subType can be dropped into a parent node.
     * Mirrors ruleEngine.ts: canDrop()
     *
     * @param parentSubType      subType of the parent node ("section" | "title" | other)
     * @param subType            subType being dropped
     * @param existingChildSubTypes subTypes of existing children in the parent
     */
    public boolean canDrop(String parentSubType, String subType, List<String> existingChildSubTypes) {
        // Only apply strict rules to poster layout blocks
        if (!"section".equals(parentSubType) && !"title".equals(parentSubType)) return true;

        // 1. Prohibit nested layout blocks
        if ("section".equals(subType) || "title".equals(subType)) return false;

        // 2. Section-specific rules
        if ("section".equals(parentSubType)) {
            if ("header".equals(subType)) {
                // Only one header allowed per section
                return existingChildSubTypes == null ||
                        existingChildSubTypes.stream().noneMatch("header"::equals);
            }
            return List.of("text", "imageContainer", "caption").contains(subType);
        }

        // 3. Title-specific rules
        if ("title".equals(parentSubType)) {
            if ("header".equals(subType)) return false;
            return List.of("text", "imageContainer", "caption").contains(subType);
        }

        return true;
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // layoutEngine.ts — applySectionInsertion
    // ═══════════════════════════════════════════════════════════════════════════

    /**
     * Computes the new layoutState, numCols, numRows after inserting a section.
     * Mirrors layoutEngine.ts: applySectionInsertion()
     *
     * Handles all insertion modes:
     *   - subType="title"  → shift existing nodes down, insert title at row 0
     *   - insertion.type="empty" or empty grid → add at (0,0)
     *   - insertion.outer=true  → add a full-width/height band at a canvas edge
     *   - insertion.groupOuter=true → split a group of panels to make room
     *   - targetId split → bisect a single target section
     */
    public InsertSectionResponse applySectionInsertion(
            Map<String, LayoutNode> layoutState,
            int numCols,
            int numRows,
            SectionInsertion insertion,
            String newSectionId,
            String subType
    ) {
        if (layoutState == null) layoutState = new HashMap<>();
        if (insertion == null) insertion = new SectionInsertion("empty", null, null, null, null);
        if (subType == null) subType = "section";

        // ── Title: shift all existing nodes down one row, add title at top ──────
        if ("title".equals(subType)) {
            Map<String, LayoutNode> next = cloneLayoutState(layoutState);
            boolean hasExistingNodes = !next.isEmpty();
            for (LayoutNode node : next.values()) {
                node.setRow(node.getRow() + 1);
            }
            next.put(newSectionId, new LayoutNode(newSectionId, 0, 0, 1, Math.max(1, numCols)));
            return new InsertSectionResponse(next, Math.max(1, numCols), hasExistingNodes ? numRows + 1 : 1, true, null);
        }

        // ── Empty grid or explicit "empty" insertion ─────────────────────────────
        if (layoutState.isEmpty() || "empty".equals(insertion.getType())) {
            Map<String, LayoutNode> next = cloneLayoutState(layoutState);
            next.put(newSectionId, new LayoutNode(newSectionId, 0, 0, 1, 1));
            return new InsertSectionResponse(next, 1, 1, true, null);
        }

        // ── Outer band: add a full-width or full-height strip at a canvas edge ───
        if (Boolean.TRUE.equals(insertion.getOuter())) {
            Map<String, LayoutNode> next = cloneLayoutState(layoutState);
            GridBounds bounds = getOccupiedGridBounds(next);
            if (bounds == null) {
                return applySectionInsertion(layoutState, numCols, numRows,
                        new SectionInsertion("empty", null, null, null, null), newSectionId, subType);
            }

            if ("top".equals(insertion.getType()) || "bottom".equals(insertion.getType())) {
                int bandSpan = 1;
                if ("top".equals(insertion.getType())) {
                    for (LayoutNode node : next.values()) {
                        if (node.getRow() >= bounds.minRow()) node.setRow(node.getRow() + bandSpan);
                    }
                }
                LayoutNode newNode = new LayoutNode(
                        newSectionId,
                        "top".equals(insertion.getType()) ? bounds.minRow() : bounds.maxRow(),
                        0,
                        bandSpan,
                        Math.max(1, numCols)
                );
                next.put(newSectionId, newNode);
                return new InsertSectionResponse(next, numCols,
                        (int) Math.max(numRows + bandSpan, bounds.maxRow() + bandSpan), true, null);
            }

            // left or right band
            int bandSpan = 1;
            if ("left".equals(insertion.getType())) {
                for (LayoutNode node : next.values()) {
                    if (node.getCol() >= bounds.minCol()) node.setCol(node.getCol() + bandSpan);
                }
            }
            LayoutNode newNode = new LayoutNode(
                    newSectionId,
                    0,
                    "left".equals(insertion.getType()) ? bounds.minCol() : bounds.maxCol(),
                    Math.max(1, numRows),
                    bandSpan
            );
            next.put(newSectionId, newNode);
            return new InsertSectionResponse(next,
                    (int) Math.max(numCols + bandSpan, bounds.maxCol() + bandSpan), numRows, true, null);
        }

        // ── Group outer: split a rectangular group of panels to make room ────────
        List<String> targetIds = insertion.getTargetIds();
        if (Boolean.TRUE.equals(insertion.getGroupOuter()) && targetIds != null && !targetIds.isEmpty()) {
            Set<String> groupIdSet = new HashSet<>(targetIds);
            Map<String, LayoutNode> next = cloneLayoutState(layoutState);

            // Collect only the group panels
            List<LayoutNode> groupNodes = new ArrayList<>();
            for (LayoutNode node : next.values()) {
                if (groupIdSet.contains(node.getId())) groupNodes.add(node);
            }

            Map<String, LayoutNode> groupMap = new HashMap<>();
            for (LayoutNode n : groupNodes) groupMap.put(n.getId(), n);
            GridBounds gBounds = getOccupiedGridBounds(groupMap);
            if (gBounds == null) return new InsertSectionResponse(layoutState, numCols, numRows, true, null);

            if ("top".equals(insertion.getType()) || "bottom".equals(insertion.getType())) {
                double H = gBounds.maxRow() - gBounds.minRow();
                double splitSpan = H / 2.0;

                for (LayoutNode node : groupNodes) {
                    node.setRowSpan(node.getRowSpan() / 2.0);
                    if ("top".equals(insertion.getType())) {
                        node.setRow(gBounds.minRow() + splitSpan + (node.getRow() - gBounds.minRow()) / 2.0);
                    } else {
                        node.setRow(gBounds.minRow() + (node.getRow() - gBounds.minRow()) / 2.0);
                    }
                }
                LayoutNode newNode = new LayoutNode(
                        newSectionId,
                        "top".equals(insertion.getType()) ? gBounds.minRow() : gBounds.minRow() + splitSpan,
                        gBounds.minCol(),
                        splitSpan,
                        gBounds.maxCol() - gBounds.minCol()
                );
                next.put(newSectionId, newNode);
                return new InsertSectionResponse(next, numCols, numRows, true, null);
            }

            if ("left".equals(insertion.getType()) || "right".equals(insertion.getType())) {
                double W = gBounds.maxCol() - gBounds.minCol();
                double splitSpan = W / 2.0;

                for (LayoutNode node : groupNodes) {
                    node.setColSpan(node.getColSpan() / 2.0);
                    if ("left".equals(insertion.getType())) {
                        node.setCol(gBounds.minCol() + splitSpan + (node.getCol() - gBounds.minCol()) / 2.0);
                    } else {
                        node.setCol(gBounds.minCol() + (node.getCol() - gBounds.minCol()) / 2.0);
                    }
                }
                LayoutNode newNode = new LayoutNode(
                        newSectionId,
                        gBounds.minRow(),
                        "left".equals(insertion.getType()) ? gBounds.minCol() : gBounds.minCol() + splitSpan,
                        gBounds.maxRow() - gBounds.minRow(),
                        splitSpan
                );
                next.put(newSectionId, newNode);
                return new InsertSectionResponse(next, numCols, numRows, true, null);
            }
        }

        // ── Target split: bisect a single section along the drop edge ────────────
        String targetId = insertion.getTargetId();
        if (targetId == null && targetIds != null && !targetIds.isEmpty()) {
            targetId = targetIds.get(0);
        }

        if (targetId == null || !layoutState.containsKey(targetId)) {
            // Fallback: append at the bottom edge of the whole canvas
            return applySectionInsertion(layoutState, numCols, numRows,
                    new SectionInsertion("bottom", null, null, true, null), newSectionId, subType);
        }

        Map<String, LayoutNode> next = cloneLayoutState(layoutState);
        int nextNumCols = Math.max(1, numCols);
        int nextNumRows = Math.max(1, numRows);

        if ("left".equals(insertion.getType()) || "right".equals(insertion.getType())) {
            LayoutNode target = next.get(targetId);
            double splitSpan = target.getColSpan() / 2.0;
            double newCol = "left".equals(insertion.getType()) ? target.getCol() : target.getCol() + splitSpan;

            target.setCol("left".equals(insertion.getType()) ? target.getCol() + splitSpan : target.getCol());
            target.setColSpan(splitSpan);

            next.put(newSectionId, new LayoutNode(newSectionId, target.getRow(), newCol, target.getRowSpan(), splitSpan));
            return new InsertSectionResponse(next, nextNumCols, nextNumRows, true, null);
        }

        // top or bottom split
        LayoutNode target = next.get(targetId);
        double splitSpan = target.getRowSpan() / 2.0;
        double newRow = "top".equals(insertion.getType()) ? target.getRow() : target.getRow() + splitSpan;

        target.setRow("top".equals(insertion.getType()) ? target.getRow() + splitSpan : target.getRow());
        target.setRowSpan(splitSpan);

        next.put(newSectionId, new LayoutNode(newSectionId, newRow, target.getCol(), splitSpan, target.getColSpan()));
        return new InsertSectionResponse(next, nextNumCols, nextNumRows, true, null);
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // layoutEngine.ts — healLayoutState
    // ═══════════════════════════════════════════════════════════════════════════

    /**
     * After deleting a node, tries to expand adjacent neighbors to fill the gap.
     * Mirrors layoutEngine.ts: healLayoutState()
     *
     * Priority order: Above → Below → Left → Right
     * Pass 1: perfect match (neighbors collectively fill the exact span).
     * Pass 2: lenient match (any adjacent neighbor).
     */
    public Map<String, LayoutNode> healLayoutState(Map<String, LayoutNode> layoutState, LayoutNode deletedNode) {
        Map<String, LayoutNode> next = cloneLayoutState(layoutState);
        next.remove(deletedNode.getId());
        if (next.isEmpty()) return next;

        double col     = deletedNode.getCol();
        double row     = deletedNode.getRow();
        double colSpan = deletedNode.getColSpan();
        double rowSpan = deletedNode.getRowSpan();

        // Pass 1: perfect coverage match
        if (tryHeal(next, col, row, colSpan, rowSpan, true)) return next;

        // Pass 2: lenient match
        tryHeal(next, col, row, colSpan, rowSpan, false);
        return next;
    }

    /**
     * Try to expand neighbors in each direction to fill the deleted gap.
     * Returns true as soon as one direction succeeds.
     *
     * Direction metadata: { name, isVertical, expandDir (+1 or -1) }
     *   Above  → expandDir=+1, vertical  (look for nodes whose bottom edge == deleted.row)
     *   Below  → expandDir=-1, vertical  (look for nodes whose top edge == deleted.row+rowSpan)
     *   Left   → expandDir=+1, horizontal
     *   Right  → expandDir=-1, horizontal
     */
    private boolean tryHeal(Map<String, LayoutNode> next,
                             double col, double row, double colSpan, double rowSpan,
                             boolean perfectOnly) {

        record Direction(String name, boolean vertical, int expandDir) {}

        List<Direction> directions = List.of(
                new Direction("Above", true,  +1),
                new Direction("Below", true,  -1),
                new Direction("Left",  false, +1),
                new Direction("Right", false, -1)
        );

        for (Direction dir : directions) {
            // The edge of the deleted cell that this direction looks for
            double targetEdge = dir.expandDir() == 1
                    ? (dir.vertical() ? row : col)
                    : (dir.vertical() ? row + rowSpan : col + colSpan);

            // The secondary axis span of the deleted node
            double deletedOtherStart = dir.vertical() ? col     : row;
            double deletedOtherSpan  = dir.vertical() ? colSpan : rowSpan;
            double deletedOtherEnd   = deletedOtherStart + deletedOtherSpan;

            // Find neighbors adjacent to that edge that overlap the secondary axis
            List<LayoutNode> neighbors = new ArrayList<>();
            for (LayoutNode n : next.values()) {
                double edge = dir.expandDir() == 1
                        ? (dir.vertical() ? n.getRow() + n.getRowSpan() : n.getCol() + n.getColSpan())
                        : (dir.vertical() ? n.getRow() : n.getCol());

                double nOtherStart = dir.vertical() ? n.getCol() : n.getRow();
                double nOtherEnd   = nOtherStart + (dir.vertical() ? n.getColSpan() : n.getRowSpan());

                boolean isAdjacent = Math.abs(edge - targetEdge) < EPSILON
                        && overlaps(nOtherStart, nOtherEnd, deletedOtherStart, deletedOtherEnd);
                if (isAdjacent) neighbors.add(n);
            }

            if (neighbors.isEmpty()) continue;

            // In perfectOnly mode, the group of neighbors must collectively cover
            // the entire secondary span of the deleted node with no gaps and no overlap.
            if (perfectOnly) {
                double minS = Double.MAX_VALUE, maxE = -Double.MAX_VALUE, sumSpan = 0;
                for (LayoutNode n : neighbors) {
                    double s = dir.vertical() ? n.getCol() : n.getRow();
                    double e = s + (dir.vertical() ? n.getColSpan() : n.getRowSpan());
                    minS = Math.min(minS, s);
                    maxE = Math.max(maxE, e);
                    sumSpan += (dir.vertical() ? n.getColSpan() : n.getRowSpan());
                }
                boolean isPerfect = Math.abs(minS - deletedOtherStart) < EPSILON
                        && Math.abs(maxE - deletedOtherEnd) < EPSILON
                        && Math.abs(sumSpan - deletedOtherSpan) < EPSILON;
                if (!isPerfect) continue;
            }

            // Expand each neighbor, checking for collisions first
            boolean expanded = false;
            for (LayoutNode n : neighbors) {
                switch (dir.name()) {
                    case "Above":
                        if (!wouldCollide(next, n.getCol(), n.getRow(), n.getColSpan(), n.getRowSpan() + rowSpan, n.getId())) {
                            n.setRowSpan(n.getRowSpan() + rowSpan);
                            expanded = true;
                        }
                        break;
                    case "Below":
                        if (!wouldCollide(next, n.getCol(), row, n.getColSpan(), n.getRowSpan() + rowSpan, n.getId())) {
                            n.setRow(row);
                            n.setRowSpan(n.getRowSpan() + rowSpan);
                            expanded = true;
                        }
                        break;
                    case "Left":
                        if (!wouldCollide(next, n.getCol(), n.getRow(), n.getColSpan() + colSpan, n.getRowSpan(), n.getId())) {
                            n.setColSpan(n.getColSpan() + colSpan);
                            expanded = true;
                        }
                        break;
                    case "Right":
                        if (!wouldCollide(next, col, n.getRow(), n.getColSpan() + colSpan, n.getRowSpan(), n.getId())) {
                            n.setCol(col);
                            n.setColSpan(n.getColSpan() + colSpan);
                            expanded = true;
                        }
                        break;
                }
            }
            if (expanded) return true;
        }
        return false;
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // Private helpers
    // ═══════════════════════════════════════════════════════════════════════════

    /** Check if two 1-D ranges (s1, e1) and (s2, e2) overlap. */
    private boolean overlaps(double s1, double e1, double s2, double e2) {
        return s1 < e2 - EPSILON && s2 < e1 - EPSILON;
    }

    /** Check if placing a node at (newCol, newRow) with given spans would collide with any existing node. */
    private boolean wouldCollide(Map<String, LayoutNode> nodes,
                                  double newCol, double newRow, double newColSpan, double newRowSpan,
                                  String excludeId) {
        for (LayoutNode n : nodes.values()) {
            if (n.getId().equals(excludeId)) continue;
            if (overlaps(n.getCol(), n.getCol() + n.getColSpan(), newCol, newCol + newColSpan)
                    && overlaps(n.getRow(), n.getRow() + n.getRowSpan(), newRow, newRow + newRowSpan)) {
                return true;
            }
        }
        return false;
    }

    /** Deep-copy a layoutState map. */
    private Map<String, LayoutNode> cloneLayoutState(Map<String, LayoutNode> layoutState) {
        Map<String, LayoutNode> clone = new LinkedHashMap<>();
        if (layoutState == null) return clone;
        for (Map.Entry<String, LayoutNode> entry : layoutState.entrySet()) {
            clone.put(entry.getKey(), new LayoutNode(entry.getValue()));
        }
        return clone;
    }

    /**
     * Compute the min/max col/row bounds of the occupied grid.
     * Returns null if layoutState is empty.
     */
    private GridBounds getOccupiedGridBounds(Map<String, LayoutNode> layoutState) {
        if (layoutState == null || layoutState.isEmpty()) return null;
        double minCol = Double.MAX_VALUE, maxCol = -Double.MAX_VALUE;
        double minRow = Double.MAX_VALUE, maxRow = -Double.MAX_VALUE;
        for (LayoutNode node : layoutState.values()) {
            minCol = Math.min(minCol, node.getCol());
            maxCol = Math.max(maxCol, node.getCol() + node.getColSpan());
            minRow = Math.min(minRow, node.getRow());
            maxRow = Math.max(maxRow, node.getRow() + node.getRowSpan());
        }
        return new GridBounds(minCol, maxCol, minRow, maxRow);
    }

    private record GridBounds(double minCol, double maxCol, double minRow, double maxRow) {}
}

package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.service.PdbRcsbClient;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ProteinMcpToolsTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static List<String> keys(JsonNode a) {
        List<String> out = new ArrayList<>();
        a.forEach(n -> out.add(n.asText()));
        return out;
    }

    /** The tools must offer exactly the styles the editor's PDB builder offers, in the same order; a new editor style needs MCP + platform support too. */
    @Test
    void theStyleChoicesMatchTheEditorsPdbBuilder() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/protein-parity/expected.json")) {
            JsonNode expected = JSON.readTree(in);
            assertEquals(keys(expected.get("structureStyles")), ProteinMcpTools.STRUCTURE_STYLES);
            assertEquals(keys(expected.get("colorStyles")), ProteinMcpTools.COLOR_STYLES);
            assertEquals(keys(expected.get("borderStyles")), ProteinMcpTools.BORDER_STYLES);
            assertEquals(keys(expected.get("shadingStyles")), ProteinMcpTools.SHADING_STYLES);
        }
    }

    @Test
    void pdbIdsAreValidatedBeforeAnythingIsRequested() {
        assertEquals("1CRN", PdbRcsbClient.normalise(" 1crn "));
        assertEquals("4HHB", PdbRcsbClient.normalise("4hhb"));
        for (String bad : new String[] {null, "", "ABC", "12345", "1CR", "../etc", "1CRN/../x", "1cr n", "AAAA", "1CR;", "http://x"}) {
            assertThrows(ResponseStatusException.class, () -> PdbRcsbClient.normalise(bad), String.valueOf(bad));
        }
    }
}

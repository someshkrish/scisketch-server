package com.scisketch.render.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Reads from the RCSB Protein Data Bank: structure files, entry summaries and text search. The only outbound destinations are the three
 * configured RCSB hosts and the only caller-controlled part of any request is a validated 4-character entry id (or a search phrase sent
 * as a JSON value), so this cannot be steered at another address. Downloads are size-capped and a few recent structures are kept in
 * memory, because restyling one protein several times in a row is the normal pattern.
 */
@Service
public class PdbRcsbClient {
    private static final Logger LOGGER = Logger.getLogger(PdbRcsbClient.class.getName());

    /** A classic PDB id: one digit then three letters or digits. */
    private static final Pattern PDB_ID = Pattern.compile("^[0-9][A-Za-z0-9]{3}$");
    public static final long MAX_STRUCTURE_BYTES = 25L * 1024 * 1024;
    private static final long MAX_JSON_BYTES = 2L * 1024 * 1024;
    private static final long CACHE_BYTES = 60L * 1024 * 1024;
    private static final Duration CACHE_TTL = Duration.ofMinutes(10);

    /** A structure file ready for the renderer. */
    public record Structure(String id, String format, String text, long bytes) {
    }

    private record Cached(Structure structure, long at) {
    }

    private static final String ENTRY_QUERY = "query($ids:[String!]!){ entries(entry_ids:$ids){ rcsb_id struct{title} exptl{method} "
            + "rcsb_entry_info{resolution_combined deposited_atom_count polymer_entity_count nonpolymer_entity_count molecular_weight} "
            + "rcsb_accession_info{initial_release_date} "
            + "polymer_entities{ rcsb_polymer_entity{pdbx_description} entity_poly{rcsb_entity_polymer_type rcsb_sample_sequence_length} "
            + "rcsb_entity_source_organism{ncbi_scientific_name} rcsb_polymer_entity_container_identifiers{auth_asym_ids} } "
            + "nonpolymer_entities{ pdbx_entity_nonpoly{comp_id name} rcsb_nonpolymer_entity_container_identifiers{auth_asym_ids} } } }";

    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final String filesUrl;
    private final String dataUrl;
    private final String searchUrl;
    private final Map<String, Cached> cache = new LinkedHashMap<>(16, 0.75f, true);
    private long cachedBytes;

    public PdbRcsbClient(ObjectMapper mapper,
            @Value("${rcsb.files-url:https://files.rcsb.org/download}") String filesUrl,
            @Value("${rcsb.data-url:https://data.rcsb.org/graphql}") String dataUrl,
            @Value("${rcsb.search-url:https://search.rcsb.org/rcsbsearch/v2/query}") String searchUrl) {
        this.mapper = mapper;
        this.filesUrl = filesUrl;
        this.dataUrl = dataUrl;
        this.searchUrl = searchUrl;
    }

    /** Validates and upper-cases an entry id; the only value ever placed in a request path. */
    public static String normalise(String id) {
        if (id == null || !PDB_ID.matcher(id.trim()).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A PDB id is 4 characters, a digit then 3 letters or digits (for example 1CRN or 4HHB).");
        }
        return id.trim().toUpperCase(Locale.ROOT);
    }

    /** The entry's mmCIF file (the format the editor loads). */
    public Structure fetchStructure(String rawId) {
        String id = normalise(rawId);
        synchronized (cache) {
            Cached c = cache.get(id);
            if (c != null && System.currentTimeMillis() - c.at() < CACHE_TTL.toMillis()) return c.structure();
        }
        byte[] bytes = get(URI.create(filesUrl + "/" + id + ".cif"), MAX_STRUCTURE_BYTES, "No PDB entry " + id + " was found.");
        Structure s = new Structure(id, "mmcif", new String(bytes, StandardCharsets.UTF_8), bytes.length);
        synchronized (cache) {
            Cached old = cache.put(id, new Cached(s, System.currentTimeMillis()));
            if (old != null) cachedBytes -= old.structure().bytes();
            cachedBytes += s.bytes();
            var it = cache.entrySet().iterator();
            while (cachedBytes > CACHE_BYTES && it.hasNext()) {
                var e = it.next();
                if (e.getKey().equals(id)) continue;
                cachedBytes -= e.getValue().structure().bytes();
                it.remove();
            }
        }
        return s;
    }

    /** Ids matching a free-text search, best match first. */
    public List<String> search(String text, int rows) {
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("query", Map.of("type", "terminal", "service", "full_text", "parameters", Map.of("value", text)));
        q.put("return_type", "entry");
        q.put("request_options", Map.of("paginate", Map.of("start", 0, "rows", rows), "sort", List.of(Map.of("sort_by", "score", "direction", "desc"))));
        byte[] body = post(URI.create(searchUrl), q);
        List<String> ids = new ArrayList<>();
        try {
            for (JsonNode hit : mapper.readTree(body).path("result_set")) {
                String id = hit.path("identifier").asText("");
                if (PDB_ID.matcher(id).matches()) ids.add(id.toUpperCase(Locale.ROOT));
            }
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The PDB search returned an unreadable answer");
        }
        return ids;
    }

    /** Summaries (title, method, resolution, molecules, ligands) of the given entries, in the order asked; missing ones are left out. */
    public List<JsonNode> entries(List<String> ids) {
        if (ids.isEmpty()) return List.of();
        List<String> clean = ids.stream().map(PdbRcsbClient::normalise).toList();
        byte[] body = post(URI.create(dataUrl), Map.of("query", ENTRY_QUERY, "variables", Map.of("ids", clean)));
        List<JsonNode> out = new ArrayList<>();
        try {
            JsonNode entries = mapper.readTree(body).path("data").path("entries");
            for (String id : clean) {
                for (JsonNode e : entries) {
                    if (id.equalsIgnoreCase(e.path("rcsb_id").asText())) out.add(e);
                }
            }
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The PDB returned an unreadable answer");
        }
        return out;
    }

    // ---- HTTP -------------------------------------------------------------------------------------------

    private byte[] get(URI uri, long maxBytes, String notFound) {
        return send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(40)).header("User-Agent", "SciSketch").GET().build(), maxBytes, notFound);
    }

    private byte[] post(URI uri, Object json) {
        try {
            HttpRequest req = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20)).header("User-Agent", "SciSketch")
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(json))).build();
            return send(req, MAX_JSON_BYTES, "Not found.");
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The PDB request could not be built");
        }
    }

    private byte[] send(HttpRequest req, long maxBytes, String notFound) {
        try {
            HttpResponse<InputStream> res = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = res.body()) {
                int status = res.statusCode();
                if (status == 404 || status == 204) throw new ResponseStatusException(HttpStatus.NOT_FOUND, notFound);
                if (status == 400) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The PDB did not accept that request.");
                if (status < 200 || status >= 300) {
                    LOGGER.warning("RCSB " + req.uri().getHost() + " answered " + status);
                    throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The PDB is not answering right now. Please try again.");
                }
                byte[] bytes = in.readNBytes((int) maxBytes + 1);
                if (bytes.length > maxBytes) {
                    throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "This structure file is larger than " + (maxBytes >> 20) + " MB, too large to draw here.");
                }
                return bytes;
            }
        } catch (ResponseStatusException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The PDB request was interrupted");
        } catch (IOException e) {
            LOGGER.warning("RCSB request failed: " + e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The PDB is not reachable right now. Please try again.");
        }
    }
}

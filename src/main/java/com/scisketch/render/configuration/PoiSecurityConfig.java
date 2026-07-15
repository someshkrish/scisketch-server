package com.scisketch.render.configuration;

import jakarta.annotation.PostConstruct;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.util.IOUtils;
import org.springframework.context.annotation.Configuration;

/**
 * Hardens Apache POI's handling of uploaded {@code .xlsx} workbooks.
 *
 * <p>XXE: POI 5.x parses OOXML with secure XML factories (external entity resolution disabled) by
 * default, so uploaded spreadsheets cannot be used to exfiltrate files or perform SSRF via external
 * entities. This class additionally caps decompression to blunt zip-bomb style DoS: a small
 * spreadsheet cannot inflate into gigabytes of heap during parsing.</p>
 */
@Configuration
public class PoiSecurityConfig {

    // Reject entries that inflate more than 100x (POI's own bomb heuristic).
    private static final double MIN_INFLATE_RATIO = 0.01d;
    // Hard ceiling on any single in-memory byte array POI allocates while reading a sheet.
    private static final int MAX_BYTE_ARRAY = 200 * 1024 * 1024;

    @PostConstruct
    public void hardenPoi() {
        ZipSecureFile.setMinInflateRatio(MIN_INFLATE_RATIO);
        IOUtils.setByteArrayMaxOverride(MAX_BYTE_ARRAY);
    }
}

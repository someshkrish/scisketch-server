package com.scisketch.render.service;

import com.scisketch.render.security.ServiceIdentityTokenService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Synchronous single-image renders on {@code scisketch-platform}: one slide or one chart as a PNG
 * at a chosen resolution (platform endpoints {@code POST /internal/slides/render} and
 * {@code POST /internal/charts/render}). The platform answers with the raw PNG bytes, which the
 * caller stores itself under the importing user.
 *
 * <p>Same internal-auth hop as {@link ThumbnailRenderService}: a signed token from
 * {@code platform.spring-service.secret} in {@code x-internal-service-token}, to
 * {@code export.microservice.url} (which points at the platform in the platform compose file).</p>
 */
@Service
public class PlatformRenderClient {

    private static final Logger LOGGER = Logger.getLogger(PlatformRenderClient.class.getName());

    private final RestTemplate restTemplate;
    private final ServiceIdentityTokenService tokenService;

    @Value("${export.microservice.url:http://scisketch-platform:8100}")
    private String platformUrl;

    @Value("${platform.spring-service.secret}")
    private String springServiceSecret;

    public PlatformRenderClient(RestTemplate restTemplate, ServiceIdentityTokenService tokenService) {
        this.restTemplate = restTemplate;
        this.tokenService = tokenService;
    }

    /** One slide of {@code sceneGraph} as a PNG; {@code dpi} 96 = the slide's native pixel size (fractional values allowed). */
    public byte[] renderSlide(Map<String, Object> sceneGraph, String slideId, double dpi) {
        Map<String, Object> body = new HashMap<>();
        body.put("sceneGraph", lean(sceneGraph, slideId));
        body.put("slideId", slideId);
        body.put("dpi", dpi);
        return post("/internal/slides/render", body);
    }

    /** The slide translated for the platform's lean renderer; content it cannot reproduce is refused (422), there is no other renderer. */
    private static com.fasterxml.jackson.databind.JsonNode lean(Map<String, Object> sceneGraph, String slideId) {
        try {
            return com.scisketch.render.export.konva.LeanPayload.of(sceneGraph, slideId == null ? null : java.util.List.of(slideId));
        } catch (com.scisketch.render.export.konva.KonvaTranslator.UnsupportedForExportException e) {
            LOGGER.warning("Slide " + slideId + " cannot be translated for rendering: " + e.getMessage());
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
        }
    }

    /** One chart re-drawn from its data as a PNG at {@code dpi}. */
    public byte[] renderChart(String chartType, Map<String, Object> chartBody, int dpi) {
        Map<String, Object> body = new HashMap<>();
        body.put("chartType", chartType);
        body.put("body", chartBody);
        body.put("dpi", dpi);
        return post("/internal/charts/render", body);
    }

    /**
     * A chart drawn FOR a placement: on a figure of the placed size (inches = placed px / 96) so its text keeps its real point size where the picture
     * ends up, and optionally without a title. Null widths/heights leave the chart's own proportions; the platform clamps to 2-20 in.
     *
     * @param widthIn  figure width in inches, or null for the chart's own
     * @param heightIn figure height in inches, or null (a lone width keeps the chart's proportions)
     */
    public record ChartFigure(Double widthIn, Double heightIn, boolean showTitle) {
        /** The figure for a picture placed {@code widthPx} x {@code heightPx} slide pixels (either may be null); null when nothing is asked for. */
        public static ChartFigure forPlacement(Double widthPx, Double heightPx, boolean showTitle) {
            if (widthPx == null && heightPx == null && showTitle) return null;
            return new ChartFigure(widthPx == null ? null : widthPx / 96.0, heightPx == null ? null : heightPx / 96.0, showTitle);
        }
    }

    /** {@link #renderChart(String, Map, int)} on a figure of the given size, optionally without a title (see {@link ChartFigure}). */
    public byte[] renderChart(String chartType, Map<String, Object> chartBody, int dpi, ChartFigure figure) {
        if (figure == null) return renderChart(chartType, chartBody, dpi);
        Map<String, Object> body = new HashMap<>();
        body.put("chartType", chartType);
        body.put("body", chartBody);
        body.put("dpi", dpi);
        if (figure.widthIn() != null) body.put("figWidthIn", Math.max(2.0, Math.min(20.0, figure.widthIn())));
        if (figure.heightIn() != null) body.put("figHeightIn", Math.max(2.0, Math.min(20.0, figure.heightIn())));
        body.put("showTitle", figure.showTitle());
        return post("/internal/charts/render", body);
    }

    /**
     * Where everything really is on one slide (platform {@code POST /internal/slides/measure}): bounds, wrapped text, draw order and the colour behind
     * each text, as JSON. {@code sceneGraph} is one slide's document, as for {@link #renderSlide}.
     */
    public com.fasterxml.jackson.databind.JsonNode measureSlide(Map<String, Object> sceneGraph, String slideId) {
        Map<String, Object> body = new HashMap<>();
        body.put("sceneGraph", lean(sceneGraph, slideId));
        body.put("slideId", slideId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setAccept(java.util.List.of(MediaType.APPLICATION_JSON));
        headers.set("x-internal-service-token", tokenService.issue(springServiceSecret, "scisketch-server"));
        try {
            ResponseEntity<com.fasterxml.jackson.databind.JsonNode> response = restTemplate.postForEntity(platformUrl + "/internal/slides/measure",
                    new HttpEntity<>(body, headers), com.fasterxml.jackson.databind.JsonNode.class);
            if (response.getBody() == null) throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The render service returned no measurements");
            return response.getBody();
        } catch (HttpStatusCodeException e) {
            LOGGER.warning("Platform /internal/slides/measure responded " + e.getStatusCode());
            if (e.getStatusCode().is4xxClientError()) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "This slide can't be measured.");
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The render service failed. Please try again.");
        } catch (RestClientException e) {
            LOGGER.severe("Platform /internal/slides/measure unreachable: " + e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The render service is unavailable. Please try again.");
        }
    }

    /** What the platform read out of a PDF: page count, plain text (capped), whether more existed than was returned, and the PDF's own title if it has one. */
    public record PdfText(int pages, String text, boolean truncated, String title) {
    }

    /** The platform refused this PDF (not a PDF, damaged, password-protected, too large). {@code getMessage()} is safe to show the user. */
    public static class PdfRejected extends RuntimeException {
        public PdfRejected(String message) {
            super(message);
        }
    }

    /**
     * The plain text of a PDF (platform {@code POST /internal/pdf/text}). PDFs are parsed on the platform, not in this API, because they come from
     * outside. Throws {@link PdfRejected} when the file itself is the problem and a 502 {@link ResponseStatusException} when the platform is.
     */
    public PdfText extractPdfText(byte[] pdf) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setAccept(java.util.List.of(MediaType.APPLICATION_JSON));
        headers.set("x-internal-service-token", tokenService.issue(springServiceSecret, "scisketch-server"));
        try {
            ResponseEntity<com.fasterxml.jackson.databind.JsonNode> response = restTemplate.postForEntity(platformUrl + "/internal/pdf/text",
                    new HttpEntity<>(pdf, headers), com.fasterxml.jackson.databind.JsonNode.class);
            com.fasterxml.jackson.databind.JsonNode b = response.getBody();
            if (b == null) throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The document service returned nothing");
            return new PdfText(b.path("pages").asInt(0), b.path("text").asText(""), b.path("truncated").asBoolean(false), b.path("title").asText(""));
        } catch (HttpStatusCodeException e) {
            LOGGER.warning("Platform /internal/pdf/text responded " + e.getStatusCode());
            if (e.getStatusCode().value() == 422) {
                String detail = "That PDF could not be read.";
                try {
                    String raw = e.getResponseBodyAsString();
                    com.fasterxml.jackson.databind.JsonNode j = new com.fasterxml.jackson.databind.ObjectMapper().readTree(raw);
                    if (j.path("detail").isTextual()) detail = j.path("detail").asText();
                } catch (Exception ignored) {
                    // keep the generic message
                }
                throw new PdfRejected(detail);
            }
            if (e.getStatusCode().value() == 413) throw new PdfRejected("That PDF is too large.");
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The document service failed. Please try again.");
        } catch (RestClientException e) {
            LOGGER.severe("Platform /internal/pdf/text unreachable: " + e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The document service is unavailable. Please try again.");
        }
    }

    /** A drawn structure: the PNG and the summary the renderer read from it (atom count, chain count, chain ids). */
    public record ProteinImage(byte[] png, Map<String, Object> info) {
    }

    /**
     * One PDB / mmCIF structure drawn with Mol* as a PNG (platform {@code POST /internal/proteins/render}). {@code body} carries format,
     * data (the file's text), label, style, camera, width, height and transparent; the platform validates all of it again.
     */
    public ProteinImage renderProtein(Map<String, Object> body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setAccept(java.util.List.of(MediaType.IMAGE_PNG));
        headers.set("x-internal-service-token", tokenService.issue(springServiceSecret, "scisketch-server"));
        try {
            ResponseEntity<byte[]> response = restTemplate.postForEntity(platformUrl + "/internal/proteins/render", new HttpEntity<>(body, headers), byte[].class);
            byte[] png = response.getBody();
            if (png == null || png.length == 0) throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The render service returned no image");
            Map<String, Object> info = new HashMap<>();
            String raw = response.getHeaders().getFirst("X-Protein-Info");
            if (raw != null) {
                try {
                    info = new com.fasterxml.jackson.databind.ObjectMapper().readValue(raw, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() { });
                } catch (java.io.IOException e) {
                    LOGGER.warning("Unreadable X-Protein-Info header");
                }
            }
            return new ProteinImage(png, info);
        } catch (HttpStatusCodeException e) {
            LOGGER.warning("Platform /internal/proteins/render responded " + e.getStatusCode());
            if (e.getStatusCode().is4xxClientError()) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "This structure can't be drawn (it may be too large or not a valid structure file).");
            }
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The render service failed or took too long. Please try again.");
        } catch (RestClientException e) {
            LOGGER.severe("Platform /internal/proteins/render unreachable: " + e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The render service is unavailable. Please try again.");
        }
    }

    private byte[] post(String path, Map<String, Object> body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setAccept(java.util.List.of(MediaType.IMAGE_PNG));
        headers.set("x-internal-service-token", tokenService.issue(springServiceSecret, "scisketch-server"));
        try {
            ResponseEntity<byte[]> response = restTemplate.postForEntity(platformUrl + path, new HttpEntity<>(body, headers), byte[].class);
            byte[] png = response.getBody();
            if (png == null || png.length == 0) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The render service returned no image");
            }
            return png;
        } catch (HttpStatusCodeException e) {
            // 4xx from the platform means the input could not be rendered (bad data, unknown chart type); do not
            // relay its body, which can carry internal detail.
            LOGGER.warning("Platform " + path + " responded " + e.getStatusCode());
            if (e.getStatusCode().is4xxClientError()) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "This image can't be rendered from the selected content.");
            }
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The render service failed. Please try again.");
        } catch (RestClientException e) {
            LOGGER.severe("Platform " + path + " unreachable: " + e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The render service is unavailable. Please try again.");
        }
    }
}

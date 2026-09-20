package com.scisketch.render.service.cloud;

import com.scisketch.render.service.CloudRequestException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GoogleDriveProviderTest {
    private static final String PPTX = "application/vnd.openxmlformats-officedocument.presentationml.presentation";
    private static final byte[] DATA = "PPTX-BYTES".getBytes(StandardCharsets.UTF_8);
    private static final String OK_JSON =
            "{\"id\":\"file-1\",\"name\":\"Deck\",\"webViewLink\":\"https://docs.google.com/presentation/d/file-1/edit\"}";

    private MockRestServiceServer server;
    private GoogleDriveProvider provider;

    @BeforeEach
    void setUp() {
        RestTemplate restTemplate = new RestTemplate();
        server = MockRestServiceServer.bindTo(restTemplate).build();
        provider = new GoogleDriveProvider(restTemplate);
    }

    @Test
    void createWithConversionAsksDriveForNativeSlidesInTheChosenFolder() {
        server.expect(requestTo(containsString("/upload/drive/v3/files?uploadType=multipart")))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer tok"))
                .andExpect(header("Content-Type", containsString("multipart/related")))
                .andExpect(header("Content-Type", containsString("boundary=scisketch-")))
                .andExpect(content().string(containsString("\"mimeType\":\"application/vnd.google-apps.presentation\"")))
                .andExpect(content().string(containsString("\"parents\":[\"folder-9\"]")))
                .andExpect(content().string(containsString("\"name\":\"Deck\"")))
                .andExpect(content().string(containsString("PPTX-BYTES")))
                .andRespond(withSuccess(OK_JSON, MediaType.APPLICATION_JSON));

        CloudFile file = provider.create("tok", "folder-9", "Deck", PPTX, DATA, true);

        assertEquals("file-1", file.id());
        assertEquals("https://docs.google.com/presentation/d/file-1/edit", file.webUrl());
        server.verify();
    }

    @Test
    void createWithoutConversionUploadsRawWithItsOwnContentType() {
        server.expect(requestTo(containsString("uploadType=multipart")))
                .andExpect(content().string(not(containsString("google-apps"))))
                .andExpect(content().string(containsString("Content-Type: application/pdf")))
                .andRespond(withSuccess(OK_JSON, MediaType.APPLICATION_JSON));

        provider.create("tok", "folder-9", "Report.pdf", "application/pdf", DATA, false);

        server.verify();
    }

    @Test
    void createIntoAMissingFolderIsReportedAsFolderNotFound() {
        server.expect(requestTo(containsString("uploadType=multipart"))).andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThrows(CloudFolderNotFoundException.class,
                () -> provider.create("tok", "gone", "Deck", PPTX, DATA, true));
    }

    @Test
    void expiredTokenOnUploadMapsToAuthExpired() {
        server.expect(requestTo(containsString("uploadType=multipart"))).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        CloudRequestException ex = assertThrows(CloudRequestException.class,
                () -> provider.create("tok", "f", "Deck", PPTX, DATA, true));
        assertEquals("CLOUD_AUTH_EXPIRED", ex.getCode());
    }

    @Test
    void serverErrorMapsToDeliveryFailedWithoutLeakingTheBody() {
        server.expect(requestTo(containsString("uploadType=multipart")))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR).body("secret provider detail"));

        CloudRequestException ex = assertThrows(CloudRequestException.class,
                () -> provider.create("tok", "f", "Deck", PPTX, DATA, true));
        assertEquals("CLOUD_DELIVERY_FAILED", ex.getCode());
        assertEquals(false, ex.getMessage().contains("secret"));
    }

    @Test
    void overwriteIsAMethodOverriddenMediaUpdateOfTheSameFileId() {
        server.expect(requestTo(containsString("/upload/drive/v3/files/file-1?uploadType=media")))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-HTTP-Method-Override", "PATCH"))
                .andExpect(header("Content-Type", PPTX))
                .andExpect(content().bytes(DATA))
                .andRespond(withSuccess(OK_JSON, MediaType.APPLICATION_JSON));

        CloudFile file = provider.overwrite("tok", "file-1", PPTX, DATA);

        assertEquals("file-1", file.id());
        server.verify();
    }

    @Test
    void overwriteOfADeletedFileIsFileNotFound() {
        server.expect(requestTo(containsString("uploadType=media"))).andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThrows(CloudFileNotFoundException.class, () -> provider.overwrite("tok", "file-1", PPTX, DATA));
    }

    @Test
    void overwriteRefusedByDriveIsReportedSoCallerCanFallBack() {
        server.expect(requestTo(containsString("uploadType=media"))).andRespond(withStatus(HttpStatus.BAD_REQUEST));

        assertThrows(CloudOverwriteRejectedException.class, () -> provider.overwrite("tok", "file-1", PPTX, DATA));
    }

    @Test
    void trashSendsATrashedPatchAndSwallowsFailures() {
        server.expect(requestTo(containsString("/drive/v3/files/old-1")))
                .andExpect(header("X-HTTP-Method-Override", "PATCH"))
                .andExpect(content().string(containsString("\"trashed\":true")))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        provider.trashQuietly("tok", "old-1");

        server.verify();
    }

    @Test
    void createFolderAtTheRootSendsNoParents() {
        server.expect(requestTo(containsString("/drive/v3/files?fields=id,name")))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer tok"))
                .andExpect(content().string(containsString("\"mimeType\":\"application/vnd.google-apps.folder\"")))
                .andExpect(content().string(not(containsString("parents"))))
                .andRespond(withSuccess("{\"id\":\"new-folder\",\"name\":\"SciSketch\"}", MediaType.APPLICATION_JSON));

        CloudFolder folder = provider.createFolder("tok", null, "SciSketch");

        assertEquals("new-folder", folder.id());
        assertEquals("SciSketch", folder.name());
    }

    @Test
    void createFolderInsideAPickedFolderSendsItAsTheParent() {
        server.expect(requestTo(containsString("/drive/v3/files")))
                .andExpect(content().string(containsString("\"parents\":[\"parent-1\"]")))
                .andRespond(withSuccess("{\"id\":\"f2\",\"name\":\"Figures\"}", MediaType.APPLICATION_JSON));

        assertEquals("f2", provider.createFolder("tok", "parent-1", "Figures").id());
    }

    @Test
    void createFolderUnderAMissingParentIsFolderNotFound() {
        server.expect(requestTo(containsString("/drive/v3/files"))).andRespond(withStatus(HttpStatus.NOT_FOUND));
        assertThrows(CloudFolderNotFoundException.class, () -> provider.createFolder("tok", "gone", "X"));
    }
}

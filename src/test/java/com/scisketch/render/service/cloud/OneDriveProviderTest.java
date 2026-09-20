package com.scisketch.render.service.cloud;

import com.scisketch.render.service.CloudRequestException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class OneDriveProviderTest {
    private static final String PPTX = "application/vnd.openxmlformats-officedocument.presentationml.presentation";
    private static final String ITEM = "{\"id\":\"item-1\",\"name\":\"Deck.pptx\",\"webUrl\":\"https://onedrive.live.com/edit?id=item-1\"}";

    private MockRestServiceServer server;
    private OneDriveProvider provider;

    @BeforeEach
    void setUp() {
        RestTemplate restTemplate = new RestTemplate();
        server = MockRestServiceServer.bindTo(restTemplate).build();
        provider = new OneDriveProvider(restTemplate);
    }

    @Test
    void smallCreateIsASinglePutIntoTheFolderThatNeverReplacesAnExistingFile() {
        byte[] data = "PPTX".getBytes();
        server.expect(requestTo("https://graph.microsoft.com/v1.0/me/drive/items/folder-1:/My%20Deck.pptx:/content?@microsoft.graph.conflictBehavior=rename"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(header("Authorization", "Bearer tok"))
                .andExpect(header("Content-Type", PPTX))
                .andExpect(content().bytes(data))
                .andRespond(withSuccess(ITEM, MediaType.APPLICATION_JSON));

        CloudFile file = provider.create("tok", "folder-1", "My Deck.pptx", PPTX, data, true);

        assertEquals("item-1", file.id());
        assertEquals("https://onedrive.live.com/edit?id=item-1", file.webUrl());
        server.verify();
    }

    @Test
    void createIntoAMissingFolderIsFolderNotFound() {
        server.expect(requestTo(containsString("/items/gone:/"))).andRespond(withStatus(HttpStatus.NOT_FOUND));
        assertThrows(CloudFolderNotFoundException.class,
                () -> provider.create("tok", "gone", "x.pptx", PPTX, new byte[]{1}, false));
    }

    @Test
    void expiredTokenMapsToAuthExpired() {
        server.expect(requestTo(containsString("/content"))).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        CloudRequestException e = assertThrows(CloudRequestException.class,
                () -> provider.create("tok", "f", "x.pptx", PPTX, new byte[]{1}, false));
        assertEquals("CLOUD_AUTH_EXPIRED", e.getCode());
    }

    @Test
    void smallOverwriteReplacesTheSameItemInPlace() {
        byte[] data = "NEW".getBytes();
        server.expect(requestTo("https://graph.microsoft.com/v1.0/me/drive/items/item-1/content"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(content().bytes(data))
                .andRespond(withSuccess(ITEM, MediaType.APPLICATION_JSON));

        assertEquals("item-1", provider.overwrite("tok", "item-1", PPTX, data).id());
        server.verify();
    }

    @Test
    void overwriteOfADeletedItemIsFileNotFound() {
        server.expect(requestTo(containsString("/items/item-1/content"))).andRespond(withStatus(HttpStatus.NOT_FOUND));
        assertThrows(CloudFileNotFoundException.class, () -> provider.overwrite("tok", "item-1", PPTX, new byte[]{1}));
    }

    @Test
    void aLockedItemIsReportedAsOverwriteRejected() {
        server.expect(requestTo(containsString("/items/item-1/content"))).andRespond(withStatus(HttpStatus.LOCKED));
        assertThrows(CloudOverwriteRejectedException.class, () -> provider.overwrite("tok", "item-1", PPTX, new byte[]{1}));
    }

    @Test
    void largeFilesUseAnUploadSessionInChunksAndNeverSendTheBearerTokenToTheUploadUrl() {
        int total = OneDriveProvider.CHUNK_SIZE + 100_000;
        byte[] data = new byte[total];
        String uploadUrl = "https://upload.example.net/session/abc";
        int lastStart = OneDriveProvider.CHUNK_SIZE;

        server.expect(requestTo("https://graph.microsoft.com/v1.0/me/drive/items/item-1/createUploadSession"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer tok"))
                .andExpect(content().string(containsString("\"@microsoft.graph.conflictBehavior\":\"replace\"")))
                .andRespond(withSuccess("{\"uploadUrl\":\"" + uploadUrl + "\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(uploadUrl))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(header("Content-Range", "bytes 0-" + (OneDriveProvider.CHUNK_SIZE - 1) + "/" + total))
                .andExpect(headerDoesNotExist("Authorization"))
                .andRespond(withStatus(HttpStatus.ACCEPTED).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"nextExpectedRanges\":[\"" + lastStart + "-\"]}"));
        server.expect(requestTo(uploadUrl))
                .andExpect(header("Content-Range", "bytes " + lastStart + "-" + (total - 1) + "/" + total))
                .andExpect(headerDoesNotExist("Authorization"))
                .andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON).body(ITEM));

        CloudFile file = provider.overwrite("tok", "item-1", PPTX, data);

        assertEquals("item-1", file.id());
        server.verify();
    }

    @Test
    void aNonHttpsUploadUrlFromTheProviderIsRefused() {
        server.expect(requestTo(containsString("createUploadSession")))
                .andRespond(withSuccess("{\"uploadUrl\":\"http://evil.example/x\"}", MediaType.APPLICATION_JSON));
        CloudRequestException e = assertThrows(CloudRequestException.class,
                () -> provider.overwrite("tok", "item-1", PPTX, new byte[OneDriveProvider.SMALL_UPLOAD_LIMIT + 1]));
        assertEquals("CLOUD_DELIVERY_FAILED", e.getCode());
    }

    @Test
    void listFoldersReturnsOnlyFoldersSortedWithTheBrowsedFolderFirst() {
        server.expect(requestTo("https://graph.microsoft.com/v1.0/me/drive/root?$select=id,name"))
                .andRespond(withSuccess("{\"id\":\"root-id\",\"name\":\"root\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://graph.microsoft.com/v1.0/me/drive/root/children?$select=id,name,folder&$top=200"))
                .andRespond(withSuccess("{\"value\":[{\"id\":\"f2\",\"name\":\"zeta\",\"folder\":{}},"
                        + "{\"id\":\"file\",\"name\":\"notes.txt\"},{\"id\":\"f1\",\"name\":\"Alpha\",\"folder\":{}}]}",
                        MediaType.APPLICATION_JSON));

        CloudFolderListing listing = provider.listFolders("tok", null);

        assertEquals("root-id", listing.current().id());
        assertEquals(java.util.List.of("Alpha", "zeta"), listing.folders().stream().map(CloudFolder::name).toList());
    }

    @Test
    void listFoldersOfAChildUsesItsItemId() {
        server.expect(requestTo("https://graph.microsoft.com/v1.0/me/drive/items/abc!1?$select=id,name"))
                .andRespond(withSuccess("{\"id\":\"abc!1\",\"name\":\"Papers\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(containsString("/items/abc!1/children")))
                .andRespond(withSuccess("{\"value\":[]}", MediaType.APPLICATION_JSON));

        assertEquals("Papers", provider.listFolders("tok", "abc!1").current().name());
    }

    @Test
    void trashIsBestEffort() {
        server.expect(requestTo("https://graph.microsoft.com/v1.0/me/drive/items/old-1"))
                .andExpect(method(HttpMethod.DELETE))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        provider.trashQuietly("tok", "old-1");
        server.verify();
    }

    @Test
    void createFolderAtTheRootPostsToRootChildrenAndNeverOverwritesASameNamedFolder() {
        server.expect(requestTo("https://graph.microsoft.com/v1.0/me/drive/root/children"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString("\"folder\":{}")))
                .andExpect(content().string(containsString("\"@microsoft.graph.conflictBehavior\":\"rename\"")))
                .andRespond(withSuccess("{\"id\":\"nf\",\"name\":\"SciSketch\"}", MediaType.APPLICATION_JSON));

        assertEquals("nf", provider.createFolder("tok", null, "SciSketch").id());
        server.verify();
    }

    @Test
    void createFolderInAChildUsesThatItemsChildrenEndpoint() {
        server.expect(requestTo("https://graph.microsoft.com/v1.0/me/drive/items/abc!1/children"))
                .andRespond(withSuccess("{\"id\":\"nf2\",\"name\":\"Figures\"}", MediaType.APPLICATION_JSON));
        assertEquals("Figures", provider.createFolder("tok", "abc!1", "Figures").name());
    }

    @Test
    void listFoldersFollowsNextPageLinksSoFoldersBeyondTheFirstPageAreFound() {
        String page2 = "https://graph.microsoft.com/v1.0/me/drive/root/children?$select=id,name,folder&$top=200&$skiptoken=abc";
        server.expect(requestTo("https://graph.microsoft.com/v1.0/me/drive/root?$select=id,name"))
                .andRespond(withSuccess("{\"id\":\"root-id\",\"name\":\"root\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://graph.microsoft.com/v1.0/me/drive/root/children?$select=id,name,folder&$top=200"))
                .andRespond(withSuccess("{\"value\":[{\"id\":\"a\",\"name\":\"Alpha\",\"folder\":{}},{\"id\":\"f\",\"name\":\"file.txt\"}],"
                        + "\"@odata.nextLink\":\"" + page2 + "\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(page2))
                .andExpect(header("Authorization", "Bearer tok"))
                .andRespond(withSuccess("{\"value\":[{\"id\":\"z\",\"name\":\"Zeta\",\"folder\":{}}]}", MediaType.APPLICATION_JSON));

        CloudFolderListing listing = provider.listFolders("tok", null);

        assertEquals(java.util.List.of("Alpha", "Zeta"), listing.folders().stream().map(CloudFolder::name).toList());
        server.verify();
    }

    @Test
    void aNextPageLinkPointingOutsideGraphIsNeverFollowed() {
        server.expect(requestTo(containsString("/me/drive/root?$select")))
                .andRespond(withSuccess("{\"id\":\"r\",\"name\":\"root\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(containsString("/root/children")))
                .andRespond(withSuccess("{\"value\":[{\"id\":\"a\",\"name\":\"Alpha\",\"folder\":{}}],"
                        + "\"@odata.nextLink\":\"https://evil.example/steal\"}", MediaType.APPLICATION_JSON));

        CloudFolderListing listing = provider.listFolders("tok", null);

        assertEquals(1, listing.folders().size());
        server.verify();
    }
}

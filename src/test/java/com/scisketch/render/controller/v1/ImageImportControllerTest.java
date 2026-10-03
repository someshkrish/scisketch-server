package com.scisketch.render.controller.v1;

import com.scisketch.render.controller.v1.ImageImportController.GraphImportRequest;
import com.scisketch.render.controller.v1.ImageImportController.SlideImportRequest;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.ImageImportService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Input validation and caller resolution in front of ImageImportService (the service has its own tests). */
class ImageImportControllerTest {

    private ImageImportService service;
    private ImageImportController controller;
    private Users user;

    @BeforeEach
    void setUp() {
        service = mock(ImageImportService.class);
        UsersRepository users = mock(UsersRepository.class);
        user = new Users();
        user.setId("u1");
        when(users.findById("u1")).thenReturn(Optional.of(user));
        controller = new ImageImportController(service, users);
    }

    private static HttpStatus status(Runnable r) {
        return (HttpStatus) assertThrows(ResponseStatusException.class, r::run).getStatusCode();
    }

    @Test
    void slideImportDelegatesWithTheResolvedUser() {
        ImageImportService.ImportedImage img = new ImageImportService.ImportedImage("f", "/u", 1, 1, 300, 300, false, 0.1, "n.png");
        when(service.importSlide(user, "poster", "ill", "s1", 300, 8.0, 6.0)).thenReturn(img);
        assertSame(img, controller.importSlide("u1", new SlideImportRequest("poster", "ill", "s1", 300, 8.0, 6.0)));
    }

    @Test
    void slideImportRejectsMissingFields() {
        for (SlideImportRequest bad : new SlideImportRequest[] {
                new SlideImportRequest(null, "ill", "s1", 300, null, null),
                new SlideImportRequest("poster", " ", "s1", 300, null, null),
                new SlideImportRequest("poster", "ill", null, 300, null, null),
                new SlideImportRequest("poster", "ill", "s1", null, null, null)}) {
            assertEquals(HttpStatus.BAD_REQUEST, status(() -> controller.importSlide("u1", bad)));
        }
        verify(service, never()).importSlide(any(), any(), any(), any(), anyInt(), any(), any());
    }

    @Test
    void graphImportDelegatesAndRejectsMissingFields() {
        Map<String, Object> body = Map.of("data", 1);
        controller.importGraph("u1", new GraphImportRequest("poster", "g1", "bar", body, 150));
        verify(service).importGraph(user, "poster", "g1", "bar", body, 150);

        assertEquals(HttpStatus.BAD_REQUEST, status(() -> controller.importGraph("u1", new GraphImportRequest(null, "g1", "bar", body, 150))));
        assertEquals(HttpStatus.BAD_REQUEST, status(() -> controller.importGraph("u1", new GraphImportRequest("poster", "", "bar", body, 150))));
        assertEquals(HttpStatus.BAD_REQUEST, status(() -> controller.importGraph("u1", new GraphImportRequest("poster", "g1", "bar", body, null))));
    }

    @Test
    void anonymousOrUnknownCallerIs401() {
        SlideImportRequest req = new SlideImportRequest("poster", "ill", "s1", 300, null, null);
        assertEquals(HttpStatus.UNAUTHORIZED, status(() -> controller.importSlide(null, req)));
        assertEquals(HttpStatus.UNAUTHORIZED, status(() -> controller.importSlide("ghost", req)));
        verify(service, never()).importSlide(any(), any(), any(), any(), anyInt(), any(), any());
    }
}

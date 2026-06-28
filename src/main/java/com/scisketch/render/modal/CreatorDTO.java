package com.scisketch.render.modal;

import java.util.List;

public record CreatorDTO(
        String id,
        String name,
        String avatar,
        String title,
        boolean verified,
        List<PreviewDTO> previews
) {}

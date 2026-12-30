// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.bff;

import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/bff/mobile")
public class BffController {

    private final MobileFeedService mobileFeedService;

    public BffController(MobileFeedService mobileFeedService) {
        this.mobileFeedService = mobileFeedService;
    }

    @GetMapping("/home-feed")
    public MobileFeedResponse getHomeFeed(
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return mobileFeedService.carregarHomeFeed(authorization);
    }
}

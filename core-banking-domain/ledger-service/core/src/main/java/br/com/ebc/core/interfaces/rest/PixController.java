// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.pix.engine.PixEngine;
import br.com.ebc.pix.engine.PixRequest;
import br.com.ebc.pix.engine.PixResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/pix")
public class PixController {

    @Autowired
    private PixEngine pixEngine;

    @PostMapping
    public ResponseEntity<?> enviarPix(@RequestBody PixRequest request) {
        try {
            PixResponse response = pixEngine.processarPix(request);
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.kyc.KycValidator;
import br.com.ebc.kyc.KycResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/kyc")
public class KycController {

    @Autowired
    private KycValidator kycValidator;

    @PostMapping("/validate")
    public ResponseEntity<KycResult> validate(
            @RequestParam String document,
            @RequestParam String birthDate,
            @RequestParam String selfieHash) {
        
        KycResult result = kycValidator.validateFullOnboarding(document, birthDate, selfieHash);
        return ResponseEntity.ok(result);
    }
}

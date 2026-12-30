// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.infrastructure.storage;
public class ObjectStorage {
    public String uploadDocument(byte[] file) {
        // Upload de documentos de clientes no S3
        return "s3://ebc-docs/file.pdf";
    }
}

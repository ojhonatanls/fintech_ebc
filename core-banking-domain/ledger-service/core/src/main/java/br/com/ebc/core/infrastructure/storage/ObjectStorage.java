package br.com.ebc.core.infrastructure.storage;
public class ObjectStorage {
    public String uploadDocument(byte[] file) {
        // Upload de documentos de clientes no S3
        return "s3://ebc-docs/file.pdf";
    }
}

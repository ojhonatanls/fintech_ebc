package br.com.ebc.core.interfaces.rest;
@RestController
public class HealthCheckController {
    @GetMapping("/health")
    public String health() { return "OK"; }
}

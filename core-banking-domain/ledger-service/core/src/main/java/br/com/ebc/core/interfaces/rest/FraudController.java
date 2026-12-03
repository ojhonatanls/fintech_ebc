package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.fraud.ml.FraudDetectionModel;
import br.com.ebc.core.fraud.ml.FraudResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/fraud")
public class FraudController {

    @Autowired
    private FraudDetectionModel fraudModel;

    @PostMapping("/analisar")
    public ResponseEntity<FraudResult> analisar(
            @RequestParam String clientId,
            @RequestParam BigDecimal amount,
            @RequestParam String mcc,
            @RequestParam String location,
            @RequestBody List<String> recentLocations) {
        
        FraudResult result = fraudModel.analyzeTransaction(clientId, amount, mcc, location, recentLocations);
        return ResponseEntity.ok(result);
    }
}

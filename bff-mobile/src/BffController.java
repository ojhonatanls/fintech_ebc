package br.com.ebc.bff;

@RestController
@RequestMapping("/bff/mobile")
public class BffController {
    
    @GetMapping("/home-feed")
    public MobileFeedResponse getHomeFeed(@RequestHeader("X-Client-Id") String clientId) {
        // Agrega dados de saldo, cartões e promoções em uma única resposta para o mobile
        return new MobileFeedResponse();
    }
}

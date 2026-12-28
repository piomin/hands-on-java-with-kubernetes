package pl.piomin.services.callme.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

@RestController
@RequestMapping("/callme")
public class CallmeController {

    private static final Logger LOGGER = LoggerFactory.getLogger(CallmeController.class);

    @Value("${VERSION:v1}")
    private String version;
    @Value("${HOSTNAME:localhost}")
    private String hostname;

    @GetMapping("/ping")
    public String ping() {
        LOGGER.info("Ping: name={}, version={}", hostname, version);
        return "I'm callme-service " + hostname + ":" + version;
    }

    private final AtomicInteger index = new AtomicInteger();

    @GetMapping("/ping-with-random-error")
    public ResponseEntity<String> pingWithRandomError() {
        int r = ThreadLocalRandom.current().nextInt(100);
        boolean fail = r % 2 == 0;
        HttpStatus status = fail ? HttpStatus.GATEWAY_TIMEOUT : HttpStatus.OK;
        LOGGER.info("Ping with random error: name={}, version={}, random={}, httpCode={}",
                hostname, version, r, status);
        String prefix = fail ? "Surprise " : "I'm callme-service ";
        return new ResponseEntity<>(prefix + hostname + " " + version, status);
    }

    @GetMapping("/ping-with-random-delay")
    public String pingWithRandomDelay() throws InterruptedException {
        int r = ThreadLocalRandom.current().nextInt(1000, 5000);
        int i = index.incrementAndGet();
        LOGGER.info("Ping with random delay: id={}, name={}, version={}, delay={}", i,
                hostname, version, r);
        Thread.sleep(r);
        return "I'm callme-service " + version;
    }

}

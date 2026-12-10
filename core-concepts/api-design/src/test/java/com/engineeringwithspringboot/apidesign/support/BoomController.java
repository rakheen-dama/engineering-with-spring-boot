package com.engineeringwithspringboot.apidesign.support;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Test-only: a bug on the server (episode 6's 500 case). Not public: deny-by-default covers it too. */
@RestController
public class BoomController {

    @GetMapping("/test/boom")
    String boom() {
        throw new IllegalStateException("NullPointer in com.engineeringwithspringboot.apidesign.Secret at line 42");
    }
}

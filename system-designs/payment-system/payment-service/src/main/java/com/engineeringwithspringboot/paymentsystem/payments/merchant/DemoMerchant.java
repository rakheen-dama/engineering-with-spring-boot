package com.engineeringwithspringboot.paymentsystem.payments.merchant;

import com.engineeringwithspringboot.paymentsystem.payments.PaymentsProperties;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Creates the merchant stand-in's account at startup, with the keys both sides are configured with. */
@Component
class DemoMerchant implements ApplicationRunner {

    private final Merchants merchants;
    private final PaymentsProperties properties;

    DemoMerchant(Merchants merchants, PaymentsProperties properties) {
        this.merchants = merchants;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        var demo = properties.demoMerchant();
        if (demo != null && demo.id() != null) {
            merchants.insert(new Merchant(demo.id(), demo.name(), demo.publishableKey(), demo.secretKey()));
        }
    }
}

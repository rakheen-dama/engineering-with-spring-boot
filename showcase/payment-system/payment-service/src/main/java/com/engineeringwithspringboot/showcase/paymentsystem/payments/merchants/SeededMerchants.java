package com.engineeringwithspringboot.showcase.paymentsystem.payments.merchants;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.PaymentsProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Ids;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Creates the two merchants of a local run when they are missing ({@code payments.seed-demo-merchants}): the demo
 * shop's, with the keys the shop is configured with, and a second one to sign in as, whose secret key nobody sees.
 */
@Component
class SeededMerchants implements ApplicationRunner {

    private final Merchants merchants;
    private final PaymentsProperties properties;

    SeededMerchants(Merchants merchants, PaymentsProperties properties) {
        this.merchants = merchants;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.seedDemoMerchants()) {
            return;
        }
        var shop = properties.demoShop();
        if (!StringUtils.hasText(shop.secretKey())) {
            throw new IllegalStateException("payments.demo-shop.secret-key is needed with payments.seed-demo-merchants");
        }
        merchants.createIfMissing(new Merchant("m_demo", "Demo Mugs", shop.publishableKey()), shop.secretKey());
        merchants.createIfMissing(new Merchant("m_other", "Other Prints", "pk_" + Ids.random(24)), Merchants.newSecretKey());
    }
}

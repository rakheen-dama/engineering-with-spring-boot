package com.engineeringwithspringboot.showcase.paymentsystem.shop.web;

import com.engineeringwithspringboot.showcase.paymentsystem.shop.ShopProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.orders.Checkout;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.orders.Order;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The checkout page and the three calls it makes to the shop's own server. No call of the page carries a card. */
@RestController
class ShopController {

    record Payment(@NotBlank String token,
                   @NotNull @Pattern(regexp = "[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}", message = "must be a UUID")
                   String idempotencyKey) {
    }

    /** @param cardFieldsUrl where the page's iframe comes from: Copperbell's origin, not ours */
    record OrderView(String id, String paymentIntent, long amount, String currency, String status, String declineCode,
                     String cardFieldsUrl) {
    }

    private final Checkout checkout;
    private final ShopProperties properties;

    ShopController(Checkout checkout, ShopProperties properties) {
        this.checkout = checkout;
        this.properties = properties;
    }

    @GetMapping("/")
    ResponseEntity<Resource> page() {
        return ResponseEntity.ok().cacheControl(CacheControl.noCache())
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .body(new ClassPathResource("shop/checkout.html"));
    }

    @PostMapping("/orders")
    @ResponseStatus(HttpStatus.CREATED)
    OrderView create(HttpServletRequest request) {
        return view(checkout.newOrder(), request);
    }

    @GetMapping("/orders/{id}")
    OrderView order(@PathVariable String id, HttpServletRequest request) {
        return view(checkout.order(id), request);
    }

    @PostMapping("/orders/{id}/pay")
    OrderView pay(@PathVariable String id, @Valid @RequestBody Payment payment, HttpServletRequest request) {
        return view(checkout.pay(id, payment.token(), payment.idempotencyKey()), request);
    }

    /** The parent is the origin the page was opened on; Copperbell shows the fields there only if it knows it. */
    private OrderView view(Order order, HttpServletRequest request) {
        var origin = request.getScheme() + "://" + request.getHeader("Host");
        var fields = properties.copperbellPublicUrl() + "/v1/elements/card.html?pk=" + encoded(properties.publishableKey())
                + "&parent=" + encoded(origin);
        return new OrderView(order.id(), order.paymentIntent(), order.amount(), order.currency(), order.status(),
                order.declineCode(), fields);
    }

    private static String encoded(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}

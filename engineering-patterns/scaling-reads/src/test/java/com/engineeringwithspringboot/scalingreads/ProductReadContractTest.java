package com.engineeringwithspringboot.scalingreads;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.math.BigDecimal;
import java.util.Map;

@ScalingReadsIntegrationTest
public abstract class ProductReadContractTest {

    @Autowired
    protected Map<String, ProductReadStrategy> strategies;

    @Autowired
    protected JdbcClient jdbc;

    protected long productId;

    protected abstract String strategy();

    protected ProductReadStrategy strategy(String name) {
        return strategies.get(name);
    }

    @BeforeEach
    void seedData() {
        jdbc.sql("DELETE FROM review").update();
        jdbc.sql("DELETE FROM product_summary").update();
        jdbc.sql("DELETE FROM product").update();
        jdbc.sql("DELETE FROM category").update();

        long catId = jdbc.sql("INSERT INTO category (name) VALUES ('Electronics') RETURNING id")
                .query((rs, _) -> rs.getLong("id")).single();

        productId = jdbc.sql("""
                INSERT INTO product (name, description, price, category_id)
                VALUES ('Wireless Mouse', 'Ergonomic wireless mouse', 29.99, :cat)
                RETURNING id
                """)
                .param("cat", catId)
                .query((rs, _) -> rs.getLong("id")).single();

        jdbc.sql("INSERT INTO review (product_id, rating, comment) VALUES (:pid, 5, 'Great!')")
                .param("pid", productId).update();
        jdbc.sql("INSERT INTO review (product_id, rating, comment) VALUES (:pid, 4, 'Good value')")
                .param("pid", productId).update();
        jdbc.sql("INSERT INTO review (product_id, rating, comment) VALUES (:pid, 3, 'Average')")
                .param("pid", productId).update();
    }

    protected boolean expectsDescription() {
        return true;
    }

    @Test
    void returnsCorrectProductView() {
        var view = strategy(strategy()).getProduct(productId);

        assertThat(view.id()).isEqualTo(productId);
        assertThat(view.name()).isEqualTo("Wireless Mouse");
        if (expectsDescription()) {
            assertThat(view.description()).isEqualTo("Ergonomic wireless mouse");
        }
        assertThat(view.price()).isEqualByComparingTo("29.99");
        assertThat(view.categoryName()).isEqualTo("Electronics");
        assertThat(view.avgRating()).isCloseTo(4.0, org.assertj.core.data.Offset.offset(0.01));
        assertThat(view.reviewCount()).isEqualTo(3);
    }

    @Test
    void throwsForUnknownProduct() {
        assertThatThrownBy(() -> strategy(strategy()).getProduct(999_999L))
                .isInstanceOf(ProductNotFoundException.class);
    }
}

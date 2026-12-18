package com.engineeringwithspringboot.showcase.scalingreads.app.catalogue;

import com.engineeringwithspringboot.showcase.scalingreads.app.changes.Changes;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.DatabaseTurns;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.InvalidInput;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.NotFound;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.Refused;
import java.math.BigDecimal;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The lists, and what the shopkeeper does. A list row is read as it lies in {@code product_summaries}, by an index that
 * has the order already: no join, no counting. Lists are opened far less often than products, so they aren't cached.
 */
@Component
public class Catalogue {

    public enum Order {
        RATING("(avg_rating, product_id) < (:value, :id)", "avg_rating DESC, product_id DESC") {
            @Override
            BigDecimal value(ListRow row) {
                return row.rating();
            }
        },
        PRICE("(price, product_id) > (:value, :id)", "price, product_id") {
            @Override
            BigDecimal value(ListRow row) {
                return row.price();
            }
        };

        private final String after;
        private final String by;

        Order(String after, String by) {
            this.after = after;
            this.by = by;
        }

        abstract BigDecimal value(ListRow row);
    }

    /** @param next what to ask with to get the rows after these; null: there are no more */
    public record Page(List<ListRow> products, String next) {
    }

    private static final Pattern CURSOR = Pattern.compile("(\\d{1,5}\\.\\d{2})_(\\d{1,18})");

    private final JdbcClient jdbc;
    private final Changes changes;
    private final DatabaseTurns database;
    private volatile List<Category> categories;

    Catalogue(JdbcClient jdbc, Changes changes, DatabaseTurns database) {
        this.jdbc = jdbc;
        this.changes = changes;
        this.database = database;
    }

    /** A fixed set, so it is read once. */
    public List<Category> categories() {
        if (categories == null) {
            categories = database.read(() -> jdbc.sql("SELECT id, slug, name FROM categories ORDER BY id").query(Category.class).list());
        }
        return categories;
    }

    private Category category(String slug) {
        return categories().stream().filter(c -> c.slug().equals(slug)).findFirst()
                .orElseThrow(() -> new NotFound("no category " + slug));
    }

    /** @param after {@link Page#next()} of the page before: the last row seen, so a new product can't shift the rest */
    public Page list(String categorySlug, Order order, String after, int limit) {
        var category = category(categorySlug);
        var cursor = CURSOR.matcher(after == null ? "" : after);
        if (after != null && !cursor.matches()) {
            throw new InvalidInput("after", "must be the next of an earlier page");
        }
        var rows = database.read(() -> {
            var query = jdbc.sql(sql(order, after != null)).param("category", category.id()).param("limit", limit + 1);
            if (after != null) {
                query = query.param("value", new BigDecimal(cursor.group(1))).param("id", Long.parseLong(cursor.group(2)));
            }
            return query.query((row, i) -> new ListRow(row.getLong("product_id"), row.getString("name"),
                    row.getBigDecimal("price"), row.getString("category_name"), row.getBigDecimal("avg_rating"),
                    row.getInt("review_count"), row.getLong("version"))).list();
        });
        if (rows.size() <= limit) {
            return new Page(rows, null);
        }
        var last = rows.get(limit - 1);
        return new Page(rows.subList(0, limit), order.value(last).toPlainString() + "_" + last.id());
    }

    static String sql(Order order, boolean continued) {
        return "SELECT * FROM product_summaries WHERE category_id = :category" + (continued ? " AND " + order.after : "")
                + " ORDER BY " + order.by + " LIMIT :limit";
    }

    /** Nothing about it can be in the cache yet, so there is nothing to mark. */
    public ListRow add(String sku, String name, String description, BigDecimal price, String categorySlug) {
        var category = category(categorySlug);
        try {
            return database.inRoom(() -> jdbc.sql("""
                    WITH p AS (INSERT INTO products (sku, name, description, price, category_id)
                               VALUES (:sku, :name, :description, :price, :category) RETURNING id, name, price, category_id)
                    INSERT INTO product_summaries (product_id, category_id, name, price, category_name)
                    SELECT id, category_id, name, price, :categoryName FROM p RETURNING *""")
                    .param("sku", sku).param("name", name).param("description", description).param("price", price)
                    .param("category", category.id()).param("categoryName", category.name())
                    .query((row, i) -> new ListRow(row.getLong("product_id"), row.getString("name"), row.getBigDecimal("price"),
                            row.getString("category_name"), row.getBigDecimal("avg_rating"), row.getInt("review_count"),
                            row.getLong("version"))).single());
        } catch (DuplicateKeyException e) {
            throw new Refused(Refused.Code.SKU_TAKEN, "there is already a product with SKU " + sku);
        }
    }

    public Changes.Saved<BigDecimal> changePrice(long product, BigDecimal price) {
        return changes.of(product, () -> {
            for (var sql : List.of("UPDATE products SET price = :price WHERE id = :product",
                    "UPDATE product_summaries SET price = :price WHERE product_id = :product")) {
                jdbc.sql(sql).param("price", price).param("product", product).update();
            }
            return price;
        });
    }
}

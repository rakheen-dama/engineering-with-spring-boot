package com.engineeringwithspringboot.showcase.scalingreads.app.web;

import com.engineeringwithspringboot.showcase.scalingreads.app.ThistlewickProperties;
import com.engineeringwithspringboot.showcase.scalingreads.app.catalogue.Books;
import com.engineeringwithspringboot.showcase.scalingreads.app.catalogue.Catalogue;
import com.engineeringwithspringboot.showcase.scalingreads.app.catalogue.Category;
import com.engineeringwithspringboot.showcase.scalingreads.app.catalogue.ListRow;
import com.engineeringwithspringboot.showcase.scalingreads.app.changes.Changes;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.Copies;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.ProductPage;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.ProductPages;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.Reading;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.RedisGate;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.Fact;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Browsing, one product's page, and what the shopkeeper does. */
@RestController
class ProductsController {

    record Products(List<ListRow> products, String next, List<Fact> facts) {
    }

    /**
     * Where this answer came from.
     *
     * @param from    {@code cache}, {@code waited} or {@code rebuilt}
     * @param copy    which copy was asked; 0: none, Redis is away
     * @param by      for {@code waited}: {@code another-reader} or {@code another-instance}
     * @param queries statements at Postgres for this request
     * @param answeredBy the instance that answered; {@code builtBy} is the one that read the page from Postgres
     */
    record Served(String from, int copy, String by, int queries, boolean redisAway, String answeredBy, String builtBy,
                  Instant builtAt) {
    }

    record Product(ProductPage product, Served served, List<Fact> facts) {
    }

    /**
     * At least one letter, digit, sign or symbol that people can see. A few that Unicode counts among them are blank: the
     * fillers of the Korean script, and the Braille pattern without dots.
     */
    private static final String SOMETHING_TO_READ =
            "(?s).*[\\p{L}\\p{N}\\p{P}\\p{S}&&[^\\u115F\\u1160\\u3164\\uFFA0\\u2800]].*|\\s*";
    private static final String NOTHING_TO_READ = "must have something to read in it";

    record NewProduct(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9_-]{0,39}", message = "must be 1 to 40 letters, digits, _ or -") String sku,
            @NotBlank @Size(max = 200) @Pattern(regexp = SOMETHING_TO_READ, message = NOTHING_TO_READ) String name,
            @NotBlank @Size(max = 2_000) @Pattern(regexp = SOMETHING_TO_READ, message = NOTHING_TO_READ) String description,
            @NotNull @DecimalMin("0.01") @DecimalMax("99999.99") @Digits(integer = 5, fraction = 2) BigDecimal price,
            @NotBlank String category) {
    }

    record Added(ListRow product, List<Fact> facts) {
    }

    record NewPrice(@NotNull @DecimalMin("0.01") @DecimalMax("99999.99") @Digits(integer = 5, fraction = 2) BigDecimal price) {
    }

    /** @param showsEverywhere every read from now on shows it; false: that may take a few seconds */
    record PriceChanged(long id, BigDecimal price, long version, boolean showsEverywhere, List<Fact> facts) {
    }

    /** @param holds {@code page}, {@code mark} or {@code nothing} */
    record CopyView(int copy, String holds, long version, String builtBy, long secondsLeft) {
    }

    record CopiesView(boolean redisAway, List<CopyView> copies) {
    }

    private final Catalogue catalogue;
    private final ProductPages pages;
    private final Copies copies;
    private final Books books;
    private final String instance;

    ProductsController(Catalogue catalogue, ProductPages pages, Copies copies, Books books, ThistlewickProperties properties) {
        this.catalogue = catalogue;
        this.pages = pages;
        this.copies = copies;
        this.books = books;
        this.instance = properties.instance();
    }

    @Operation(summary = "The shop's categories")
    @GetMapping("/api/categories")
    List<Category> categories() {
        return catalogue.categories();
    }

    @Operation(summary = "The products of a category, best rated or cheapest first; next continues after the last one")
    @GetMapping("/api/products")
    Products list(@RequestParam String category,
                  @RequestParam(defaultValue = "rating") @Pattern(regexp = "rating|price", message = "must be rating or price") String order,
                  @RequestParam(required = false) String after,
                  @RequestParam(defaultValue = "24") @Min(1) @Max(100) int limit) {
        var page = catalogue.list(category, Catalogue.Order.valueOf(order.toUpperCase(Locale.ROOT)), after, limit);
        return new Products(page.products(), page.next(), List.of(new Fact("list",
                "%d rows read from the summary table in index order: no join, no reviews counted, not cached".formatted(page.products().size()))));
    }

    @Operation(summary = "A product's page: from the cache, or rebuilt once for everybody who is waiting")
    @GetMapping("/api/products/{id}")
    Product product(@PathVariable long id) {
        var reading = pages.read(id);
        var page = reading.page();
        return new Product(page, new Served(key(reading.from()), reading.copy(),
                reading.from() == Reading.From.WAITED ? key(reading.by()) : null, reading.queries(),
                reading.found() == Reading.Found.REDIS_AWAY, instance, page.builtBy(), page.builtAt()), Facts.of(reading));
    }

    @Operation(summary = "Add a product. The SKU is unique, so sending it twice adds it once")
    @PostMapping("/api/products")
    @ResponseStatus(HttpStatus.CREATED)
    Added add(@Valid @RequestBody NewProduct body) {
        var row = catalogue.add(body.sku(), body.name().strip(), body.description().strip(), body.price(), body.category());
        return new Added(row, List.of(new Fact("added", "Added as product %d, version 1. Nothing of it is in the cache yet".formatted(row.id()))));
    }

    @Operation(summary = "Change a price")
    @PutMapping("/api/products/{id}/price")
    PriceChanged price(@PathVariable long id, @Valid @RequestBody NewPrice body) {
        Changes.Saved<BigDecimal> saved = catalogue.changePrice(id, body.price());
        return new PriceChanged(id, saved.value(), saved.version(), saved.marked(), Facts.of("Price", saved));
    }

    @Operation(summary = "What each of the page's copies in Redis holds")
    @GetMapping("/api/products/{id}/copies")
    CopiesView copies(@PathVariable long id) {
        try {
            return new CopiesView(false, copies.all(id).stream().map(copy -> new CopyView(copy.copy(),
                    copy.version() == 0 ? "nothing" : copy.page() == null ? "mark" : "page", copy.version(),
                    copy.page() == null ? null : copy.page().builtBy(), copy.secondsLeft())).toList());
        } catch (RedisGate.Away e) {
            return new CopiesView(true, List.of());
        }
    }

    @Operation(summary = "Counts the product's reviews and compares them with its summary and every cached copy")
    @GetMapping("/api/products/{id}/check")
    Books.Check check(@PathVariable long id) {
        return books.check(id);
    }

    private static String key(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}

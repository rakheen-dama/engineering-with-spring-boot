package com.engineeringwithspringboot.elasticsearch.basics;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;

@RestController
@RequestMapping("/books")
class BookController {

    private final BookCatalog catalog;

    BookController(BookCatalog catalog) {
        this.catalog = catalog;
    }

    @PostMapping("/index")
    void createIndex() throws IOException {
        catalog.createIndex();
    }

    @PutMapping("/{id}")
    Written add(@PathVariable String id, @RequestBody Book book) throws IOException {
        return catalog.add(new Book(id, book.title(), book.author(), book.description(),
                book.price(), book.publishDate(), book.categories()));
    }

    @GetMapping("/{id}")
    ResponseEntity<Book> get(@PathVariable String id) throws IOException {
        return ResponseEntity.of(catalog.get(id));
    }

    @GetMapping
    List<Book> search(@RequestParam String title, @RequestParam(defaultValue = "1000000") double maxPrice)
            throws IOException {
        return catalog.search(title, maxPrice);
    }
}

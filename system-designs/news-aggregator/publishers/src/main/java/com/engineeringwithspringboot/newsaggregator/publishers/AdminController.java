package com.engineeringwithspringboot.newsaggregator.publishers;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The knobs the tests and the demo turn: create publishers, publish and correct, hold images, drop pushes. */
@RestController
@RequestMapping("/admin")
class AdminController {

    record NewPublisher(String id, String name, String region, boolean websub) {
    }

    record PublisherView(String id, String name, String region, boolean websub, String feedUrl) {
    }

    record Stats(long feedRequests, long notModified, long feedBytes, long imageRequests, long pushesSent,
                 long pushesDropped, int subscriptions) {
    }

    private final Newsroom newsroom;
    private final Hub hub;
    private final PublishersProperties properties;

    AdminController(Newsroom newsroom, Hub hub, PublishersProperties properties) {
        this.newsroom = newsroom;
        this.hub = hub;
        this.properties = properties;
    }

    @PostMapping("/publishers")
    PublisherView create(@RequestBody NewPublisher request) {
        return view(newsroom.create(request.id(), request.name(), request.region(), request.websub()));
    }

    @GetMapping("/publishers")
    List<PublisherView> list() {
        return newsroom.all().stream().map(this::view).toList();
    }

    @PostMapping("/publishers/{id}/items")
    List<Item> publish(@PathVariable String id, @RequestBody List<Newsroom.Draft> drafts) {
        return newsroom.publish(id, drafts);
    }

    @PatchMapping("/publishers/{id}/items/{guid}")
    Item correct(@PathVariable String id, @PathVariable String guid, @RequestBody Newsroom.Correction correction) {
        return newsroom.correct(id, guid, correction);
    }

    /**
     * Image requests to this publisher wait until released (or {@code publishers.image-hold-max}). Holding again
     * keeps the hold that is there, so one release frees every request held before it.
     */
    @PostMapping("/publishers/{id}/images/hold")
    void hold(@PathVariable String id) {
        newsroom.get(id).imageHold.compareAndSet(null, new CountDownLatch(1));
    }

    @PostMapping("/publishers/{id}/images/release")
    void release(@PathVariable String id) {
        var hold = newsroom.get(id).imageHold.getAndSet(null);
        if (hold != null) {
            hold.countDown();
        }
    }

    /** The hub loses the next {@code count} pushes for this publisher. */
    @PostMapping("/publishers/{id}/hub/drop")
    void drop(@PathVariable String id, @RequestParam(defaultValue = "1") int count) {
        newsroom.get(id).dropNextPushes.addAndGet(count);
    }

    @GetMapping("/publishers/{id}/stats")
    Stats stats(@PathVariable String id) {
        var p = newsroom.get(id);
        return new Stats(p.feedRequests.get(), p.notModified.get(), p.feedBytes.get(), p.imageRequests.get(),
                p.pushesSent.get(), p.pushesDropped.get(),
                hub.subscriptions(Rss.feedUrl(properties.baseUrl().toString(), p)).size());
    }

    /** The hub's work in progress: subscription requests not yet verified. */
    @GetMapping("/hub")
    Map<String, Integer> hub() {
        return Map.of("verifying", hub.verifying.get());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(Newsroom.NotFound.class)
    ProblemDetail notFound(Newsroom.NotFound e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    private PublisherView view(Publisher p) {
        return new PublisherView(p.id, p.name, p.region, p.websub, Rss.feedUrl(properties.baseUrl().toString(), p));
    }
}

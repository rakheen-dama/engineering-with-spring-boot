package com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.WalletApplication;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Account;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Accounts;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.DatabaseErrors;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Postgres;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Together;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Customers pay one account as fast as they are answered, each from an account of their own: one row for its balance (a
 * person's) against eight (a shop's), and eight without the triggers that check every movement at commit. The options
 * take turns in every round, so that a machine that gets busier is as hard on each. Calls the ledger itself, or with the
 * argument {@code http} through the service's web layer, with the journeys' own loads: 40 customers in the lunch rush, and
 * two people paying each other 200 times, 32 at once.
 */
public final class MeasureBusyAccount {

    private static final int[] CLIENTS = {1, 4, 16, 64};
    private static final String TOKEN = "only-for-measuring-2";
    private static final int ROUNDS = 3;
    private static final long SECONDS = 5;

    private record Run(double perSecond, double p50, double p99, Map<String, Long> refused) {
    }

    /** Empty: paid. Otherwise why not. */
    private interface Payments {
        String pay(Account from, Account to, long amount);
    }

    /** The one endpoint the measurement needs; the service's own come with its API. */
    @RestController
    @ConditionalOnProperty("measuring")          // the tests' component scan finds it too
    static class Endpoint {

        private final Ledger ledger;
        private final Accounts accounts;

        Endpoint(Ledger ledger, Accounts accounts) {
            this.ledger = ledger;
            this.accounts = accounts;
        }

        @PostMapping("/internal/measure/{from}/{to}/{amount}")
        String pay(@PathVariable String from, @PathVariable String to, @PathVariable long amount) {
            var payer = accounts.withId(from).orElseThrow();
            return ledger.post(Posting.transfer(payer, accounts.withId(to).orElseThrow(), amount, null,
                    new IdempotencyKey(payer.userId(), UUID.randomUUID().toString()))).movement().id();
        }
    }

    private record Option(String name, Account.Kind kind, boolean walls) {
    }

    private static final List<Option> OPTIONS = List.of(new Option("one row", Account.Kind.PERSON, true),
            new Option("eight rows", Account.Kind.SHOP, true), new Option("eight rows, no triggers", Account.Kind.SHOP, false));

    private MeasureBusyAccount() {
    }

    public static void main(String[] args) throws Exception {
        try (var app = new SpringApplicationBuilder(WalletApplication.class, Endpoint.class).run(
                "--measuring=true", "--spring.config.name=wallet-service", "--server.port=0", "--management.server.port=0", "--LOG_FORMAT=",
                "--management.tracing.export.enabled=false", "--WALLET_CREATE_TOPICS=false",
                "--KAFKA_BOOTSTRAP_SERVERS=127.0.0.1:9", "--WALLET_DB_URL=" + Postgres.url("wallet"),
                "--WALLET_DB_PASSWORD=" + Postgres.PASSWORD, "--WALLET_OWNER_DB_PASSWORD=" + Postgres.PASSWORD,
                "--GATEWAY_TO_WALLET_TOKEN=only-for-measuring-1", "--FUNDING_TO_WALLET_TOKEN=" + TOKEN)) {
            var ledger = app.getBean(Ledger.class);
            var accounts = app.getBean(Accounts.class);
            var customers = IntStream.range(0, 64).mapToObj(i -> open(accounts, Account.Kind.PERSON)).toList();
            for (var customer : customers) {
                ledger.post(Posting.outside(Kind.TOP_UP, customer, 1_000_000, "tu_" + customer.id(),
                        new IdempotencyKey(IdempotencyKey.FUNDING, customer.id())));
            }
            var http = args.length > 0 && args[0].equals("http");
            var payments = http ? overHttp(app.getEnvironment().getRequiredProperty("local.server.port")) : direct(ledger);
            for (var option : OPTIONS) {
                run(payments, customers, open(accounts, option.kind()), 16);          // warm-up
            }
            System.out.printf("%nprocessors: %d, pool: 20, %d rounds of %d s, medians%n%n",
                    Runtime.getRuntime().availableProcessors(), ROUNDS, SECONDS);
            System.out.println("| clients | balance in | payments/s | p50 ms | p99 ms | refused |");
            System.out.println("|---:|---|---:|---:|---:|---:|");
            for (int clients : http ? new int[] {40, 64} : CLIENTS) {
                var runs = new ArrayList<List<Run>>();
                OPTIONS.forEach(option -> runs.add(new ArrayList<>()));
                for (int round = 0; round < ROUNDS; round++) {
                    for (int i = 0; i < OPTIONS.size(); i++) {
                        var option = OPTIONS.get(i);
                        triggers(option.walls());
                        runs.get(i).add(run(payments, customers, open(accounts, option.kind()), clients));
                    }
                }
                for (int i = 0; i < OPTIONS.size(); i++) {
                    var of = runs.get(i);
                    System.out.printf("| %d | %s | %.0f | %.1f | %.1f | %s |%n", clients, OPTIONS.get(i).name(),
                            median(of.stream().mapToDouble(Run::perSecond)), median(of.stream().mapToDouble(Run::p50)),
                            median(of.stream().mapToDouble(Run::p99)), of.stream().flatMap(run -> run.refused().entrySet().stream())
                                    .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, Long::sum)));
                }
            }
            triggers(true);
            System.out.println();
            for (int round = 0; round < 5; round++) {
                backAndForth(payments, customers.get(0), customers.get(1));
            }
        }
    }

    private static void backAndForth(Payments payments, Account ada, Account ben) {
        var left = new AtomicLong(200);
        var started = System.nanoTime();
        var answers = Together.run(32, worker -> {
            var mine = new ArrayList<String>();
            for (var n = left.decrementAndGet(); n >= 0; n = left.decrementAndGet()) {
                mine.add(n % 2 == 0 ? payments.pay(ada, ben, 100) : payments.pay(ben, ada, 100));
            }
            return mine;
        }).stream().flatMap(List::stream).toList();
        System.out.printf("back and forth, 200 payments, 32 at once: %d ms, %d paid%n",
                (System.nanoTime() - started) / 1_000_000, answers.stream().filter(String::isEmpty).count());
    }

    private static Payments direct(Ledger ledger) {
        return (from, to, amount) -> {
            try {
                ledger.post(Posting.transfer(from, to, amount, null,
                        new IdempotencyKey(from.userId(), UUID.randomUUID().toString())));
                return "";
            } catch (RuntimeException e) {
                return DatabaseErrors.noConnection(e) ? "no connection" : DatabaseErrors.tooSlow(e) ? "lock" : e.toString();
            }
        };
    }

    private static Payments overHttp(String port) {
        var client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        return (from, to, amount) -> {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/internal/measure/" + from.id()
                    + "/" + to.id() + "/" + amount)).header("X-Caller-Token", TOKEN)
                    .POST(HttpRequest.BodyPublishers.noBody()).build();
            try {
                var answer = client.send(request, HttpResponse.BodyHandlers.ofString());
                return answer.statusCode() == 200 ? "" : answer.statusCode() + " " + answer.body();
            } catch (IOException e) {
                return e.getClass().getSimpleName();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        };
    }

    private static Run run(Payments payments, List<Account> customers, Account payee, int clients) {
        var end = System.nanoTime() + SECONDS * 1_000_000_000L;
        var refused = new ConcurrentHashMap<String, Long>();
        var started = System.nanoTime();
        var times = Together.run(clients, client -> {
            var customer = customers.get(client);
            var mine = new ArrayList<Long>();
            while (System.nanoTime() < end) {
                var from = System.nanoTime();
                var answer = payments.pay(customer, payee, 1);
                if (answer.isEmpty()) {
                    mine.add(System.nanoTime() - from);
                } else {
                    refused.merge(answer, 1L, Long::sum);
                }
            }
            return mine;
        });
        var seconds = (System.nanoTime() - started) / 1e9;
        var sorted = times.stream().flatMap(List::stream).mapToLong(Long::longValue).sorted().toArray();
        return new Run(sorted.length / seconds, sorted[sorted.length / 2] / 1e6,
                sorted[(int) (sorted.length * 0.99)] / 1e6, refused);
    }

    private static Account open(Accounts accounts, Account.Kind kind) {
        return accounts.open(kind, "m-" + UUID.randomUUID().toString().substring(0, 18), "Measured").orElseThrow();
    }

    private static void triggers(boolean on) throws SQLException {
        try (var admin = Postgres.admin(); var statement = admin.createStatement()) {
            for (var table : new String[] {"movements", "entries"}) {
                statement.execute("ALTER TABLE " + table + (on ? " ENABLE" : " DISABLE") + " TRIGGER movement_adds_up");
            }
        }
    }

    private static double median(java.util.stream.DoubleStream values) {
        var sorted = values.sorted().toArray();
        return sorted[sorted.length / 2];
    }
}

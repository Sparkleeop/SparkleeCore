package dev.sparklee.core.module.modules.auctionhouse;

import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.text.Messages;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

/**
 * Async Discord webhook posts for listings and purchases. Disabled by default;
 * the configured URL stays in memory only and is never written to logs or
 * exception messages. HTTP work runs on the scheduler's async pool.
 */
public final class WebhookNotifier {

    private final WebhookSettings settings;
    private final Messages messages;
    private final SparkleeScheduler scheduler;
    private final Logger logger;
    private final HttpClient client;
    private final AtomicBoolean warnedFailure = new AtomicBoolean(false);

    public WebhookNotifier(
            WebhookSettings settings, Messages messages, SparkleeScheduler scheduler, Logger logger) {
        this(settings, messages, scheduler, logger, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(Math.max(1, settings.timeoutSeconds())))
                .build());
    }

    WebhookNotifier(
            WebhookSettings settings, Messages messages, SparkleeScheduler scheduler, Logger logger, HttpClient client) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.client = Objects.requireNonNull(client, "client");
    }

    public boolean enabled() {
        return settings.enabled() && !settings.url().isBlank();
    }

    public CompletableFuture<Void> notifyListing(AuctionListing listing, String formattedPrice) {
        if (!enabled() || !settings.notifyListings()) {
            return CompletableFuture.completedFuture(null);
        }
        String title = plain("webhook.listing-title");
        String description = plain("webhook.listing-description",
                "seller", listing.sellerName(),
                "item", listingName(listing),
                "price", formattedPrice,
                "currency", listing.currencyId());
        return post(listing.id(), title, description, 0x2ECC71);
    }

    public CompletableFuture<Void> notifyPurchase(AuctionListing listing, String formattedPrice) {
        if (!enabled() || !settings.notifyPurchases()) {
            return CompletableFuture.completedFuture(null);
        }
        String title = plain("webhook.purchase-title");
        String description = plain("webhook.purchase-description",
                "buyer", listing.buyerName() == null ? "?" : listing.buyerName(),
                "seller", listing.sellerName(),
                "item", listingName(listing),
                "price", formattedPrice,
                "currency", listing.currencyId());
        return post(listing.id(), title, description, 0xF1C40F);
    }

    private CompletableFuture<Void> post(String listingId, String title, String description, int color) {
        String body = payload(title, description, color);
        CompletableFuture<Void> done = new CompletableFuture<>();
        try {
            scheduler.executeAsync(() -> {
                try {
                    HttpRequest request = HttpRequest.newBuilder(URI.create(settings.url()))
                            .timeout(Duration.ofSeconds(settings.timeoutSeconds()))
                            .header("Content-Type", "application/json")
                            .header("User-Agent", "SparkleeCore-AuctionHouse")
                            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                            .build();
                    HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
                    int status = response.statusCode();
                    if (status < 200 || status >= 300) {
                        warnOnce("auctionhouse: Discord webhook returned HTTP " + status
                                + " for listing " + listingId + " (URL omitted)");
                        done.completeExceptionally(new IllegalStateException("webhook HTTP " + status));
                    } else {
                        done.complete(null);
                    }
                } catch (Throwable error) {
                    warnOnce("auctionhouse: Discord webhook request failed for listing " + listingId
                            + " (" + error.getClass().getSimpleName() + "; URL omitted)");
                    done.completeExceptionally(new IllegalStateException("webhook request failed"));
                }
            });
        } catch (Throwable error) {
            warnOnce("auctionhouse: could not schedule Discord webhook for listing " + listingId);
            done.completeExceptionally(new IllegalStateException("webhook scheduling failed"));
        }
        return done;
    }

    private void warnOnce(String message) {
        if (warnedFailure.compareAndSet(false, true)) {
            logger.warning(message);
        }
    }

    private String payload(String title, String description, int color) {
        StringBuilder json = new StringBuilder();
        json.append('{');
        if (!settings.username().isBlank()) {
            json.append("\"username\":\"").append(escape(settings.username())).append("\",");
        }
        if (!settings.avatarUrl().isBlank()) {
            json.append("\"avatar_url\":\"").append(escape(settings.avatarUrl())).append("\",");
        }
        json.append("\"embeds\":[{\"title\":\"").append(escape(title))
                .append("\",\"description\":\"").append(escape(description))
                .append("\",\"color\":").append(color).append("}]}");
        return json.toString();
    }

    private String plain(String key, String... placeholders) {
        try {
            return PlainTextComponentSerializer.plainText().serialize(messages.get(key, placeholders));
        } catch (RuntimeException ex) {
            return key;
        }
    }

    private static String listingName(AuctionListing listing) {
        try {
            var item = ItemCodec.decode(listing.itemData());
            String material = item.getType() == null ? "item" : item.getType().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
            return item.getAmount() + "x " + material;
        } catch (RuntimeException ex) {
            return "item";
        }
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }
}

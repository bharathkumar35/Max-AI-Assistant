package com.jarvis.agent.service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import io.github.cdimascio.dotenv.Dotenv;

public class WebSearchService {

    private static final String API_URL =
            "https://api.tavily.com/search";

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final String apiKey;

    public WebSearchService() {

        Dotenv dotenv = Dotenv.configure()
                .ignoreIfMissing()
                .load();

        this.apiKey = dotenv.get("TAVILY_API_KEY");

        this.objectMapper = new ObjectMapper();

        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    public boolean isAvailable() {

        return apiKey != null && !apiKey.isBlank();
    }

    public String search(String query)
            throws IOException, InterruptedException {

        if (!isAvailable()) {
            throw new IOException(
                    "Tavily API key is not configured."
            );
        }

        if (query == null || query.isBlank()) {
            throw new IOException(
                    "Search query cannot be empty."
            );
        }

        String searchQuery = query.trim()
                .replaceAll("(?i)\\blay test\\b", "latest")
                .replaceAll("(?i)\\blate test\\b", "latest")
                .replaceAll("\\s+", " ");

        String normalized =
                searchQuery.toLowerCase(Locale.ROOT);

        java.time.LocalDate today =
                java.time.LocalDate.now();

        boolean dailySearch = normalized.matches(
                "(?s).*\\b(today|tonight|breaking|right now)\\b.*"
        ) || normalized.contains(
                "\u0C08 \u0C30\u0C4B\u0C1C\u0C41"
        ) || normalized.contains(
                "\u0C08\u0C30\u0C4B\u0C1C\u0C41"
        );

        boolean weeklySearch = normalized.matches(
                "(?s).*\\b(this week|past week|last seven days)\\b.*"
        ) || normalized.contains(
                "\u0C08 \u0C35\u0C3E\u0C30\u0C02"
        );

        boolean monthlySearch = normalized.matches(
                "(?s).*\\b(this month|past month|last 30 days)\\b.*"
        );

        boolean recentSearch = normalized.matches(
                "(?s).*\\b(latest|recent|current|currently|present|new)\\b.*"
        ) || normalized.contains(
                "\u0C24\u0C3E\u0C1C\u0C3E"
        ) || normalized.contains(
                "\u0C07\u0C2A\u0C4D\u0C2A\u0C41\u0C21\u0C41"
        ) || normalized.contains(
                "\u0C2A\u0C4D\u0C30\u0C38\u0C4D\u0C24\u0C41\u0C24"
        ) || normalized.contains(
                "\u0C15\u0C4A\u0C24\u0C4D\u0C24"
        );

        boolean upcomingSearch = normalized.matches(
                "(?s).*\\b(upcoming|next week|next month|"
                + "next year|tomorrow|release date|"
                + "when will|scheduled)\\b.*"
        );

        boolean entertainmentSearch = normalized.matches(
                "(?s).*\\b(movies?|cinema|films?|ott|"
                + "netflix|prime video|hotstar|aha|"
                + "streaming|series|avengers)\\b.*"
        ) || normalized.contains(
                "\u0C38\u0C3F\u0C28\u0C3F\u0C2E\u0C3E"
        );

        boolean newsSearch = normalized.matches(
                "(?s).*\\b(news|headlines|breaking news)\\b.*"
        ) || normalized.contains(
                "\u0C35\u0C3E\u0C30\u0C4D\u0C24"
        );

        boolean explicitCalendarPeriod = normalized.matches(
                "(?s).*\\b(january|february|march|april|may|"
                + "june|july|august|september|october|"
                + "november|december|20[2-9][0-9])\\b.*"
        );

        boolean releaseSearch = normalized.matches(
                "(?s).*\\b(releases?|released|premiere|"
                + "streaming|available|running)\\b.*"
        );

        boolean timeSensitive =
                dailySearch
                || weeklySearch
                || monthlySearch
                || recentSearch
                || upcomingSearch
                || (entertainmentSearch && releaseSearch);

        // Add date context without replacing requested dates.

        if (timeSensitive && !searchQuery.contains(today.toString())) {

            searchQuery += " as of " + today;
        }

        // Improve regional relevance for Telugu entertainment.

        if (entertainmentSearch
                && (normalized.contains("telugu")
                || normalized.contains("\u0C24\u0C46\u0C32\u0C41\u0C17\u0C41"))) {

            if (!normalized.contains("telugu")) {
                searchQuery += " Telugu";
            }

            if (!normalized.contains("india")) {
                searchQuery += " India";
            }
        }

        ObjectNode requestBody =
                objectMapper.createObjectNode();

        requestBody.put("query", searchQuery);
        requestBody.put("search_depth", "basic");
        requestBody.put("max_results", 5);
        requestBody.put("include_answer", false);
        requestBody.put("include_raw_content", false);
        requestBody.put("auto_parameters", false);

        String timeRange = null;

        // Publication dates and movie release dates are different.
        // Avoid excluding older announcements of future releases.

        // Preserve freshness even when AI adds a calendar date.

        if (!upcomingSearch) {

            if (dailySearch && !entertainmentSearch) {

                timeRange = "day";

            } else if (weeklySearch) {

                timeRange = "week";

            } else if (monthlySearch) {

                timeRange = "month";

            } else if (!explicitCalendarPeriod) {

                if (recentSearch && newsSearch) {

                    timeRange = "week";

                } else if (recentSearch || dailySearch) {

                    timeRange = "month";
                }
            }
        }

        // Prefer news-oriented results for current news requests.

        if (newsSearch
                && !entertainmentSearch
                && !upcomingSearch
                && (dailySearch || weeklySearch || recentSearch)) {

            requestBody.put("topic", "news");

            System.out.println(
                    "MAX: News search mode enabled."
            );
        }

        boolean officeholderSearch = normalized.matches(
                "(?s).*\\b(prime minister|chief minister|"
                + "president|governor|ceo|chairman|"
                + "managing director)\\b.*"
        );

        if (officeholderSearch
                && recentSearch
                && !dailySearch
                && !weeklySearch
                && !monthlySearch
                && !newsSearch
                && !upcomingSearch) {

            timeRange = null;

            System.out.println(
                    "MAX: Allowing older official officeholder sources."
            );
        }

        if (timeRange != null) {

            requestBody.put("time_range", timeRange);

            System.out.println(
                    "MAX: Search freshness filter: " + timeRange
            );

        } else {

            System.out.println(
                    "MAX: No publication-date restriction."
            );
        }

        System.out.println(
                "MAX: Search query: " + searchQuery
        );


        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(API_URL))
                .timeout(Duration.ofSeconds(30))
                .header(
                        "Authorization",
                        "Bearer " + apiKey
                )
                .header(
                        "Content-Type",
                        "application/json"
                )
                .POST(
                        HttpRequest.BodyPublishers.ofString(
                                objectMapper.writeValueAsString(
                                        requestBody
                                )
                        )
                )
                .build();

        System.out.println(
                "MAX: Searching the internet..."
        );

        HttpResponse<String> response = null;

        final int maxAttempts = 2;

        for (int attempt = 1;
                attempt <= maxAttempts;
                attempt++) {

            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedException(
                        "Internet search cancelled."
                );
            }

            System.out.println(
                    "MAX: Tavily search attempt: "
                            + attempt
                            + "/"
                            + maxAttempts
            );

            try {

                response = httpClient.send(
                        request,
                        HttpResponse.BodyHandlers.ofString()
                );

                break;

            } catch (
                    java.net.ConnectException
                    | java.net.http.HttpConnectTimeoutException e
            ) {

                System.out.println(
                        "MAX: Tavily connection failure: "
                                + e.getClass().getSimpleName()
                );

                if (attempt >= maxAttempts) {

                    throw new IOException(
                            "Tavily connection unavailable "
                                    + "after two attempts.",
                            e
                    );
                }

                System.out.println(
                        "MAX: Retrying Tavily in 2 seconds..."
                );

                Thread.sleep(2000);

            } catch (InterruptedException e) {

                Thread.currentThread().interrupt();

                throw e;
            }
        }

        if (response == null) {

            throw new IOException(
                    "Tavily returned no HTTP response."
            );
        }

        int status = response.statusCode();

        System.out.println(
                "MAX: Tavily HTTP status: " + status
        );

        if (status == 401 || status == 403) {

            throw new IOException(
                    "Tavily authentication failed."
            );
        }

        if (status == 402 || status == 432) {

            throw new IOException(
                    "Tavily search credits or plan limit reached."
            );
        }

        if (status == 429) {

            throw new IOException(
                    "Tavily rate limit reached."
            );
        }

        if (status != 200) {

            throw new IOException(
                    "Internet search failed. HTTP " + status
            );
        }

        JsonNode root =
                objectMapper.readTree(response.body());

        JsonNode results = root.path("results");

        if (!results.isArray() || results.isEmpty()) {

            System.out.println(
                    "MAX: No internet search results found."
            );

            return "";
        }

        StringBuilder searchResults =
                new StringBuilder();

        int count = 0;

        java.util.Set<String> seenUrls =
                new java.util.HashSet<>();

        for (JsonNode result : results) {

            if (count >= 5) {
                break;
            }

            String title =
                    result.path("title").asText("");

            String url =
                    result.path("url").asText("");

            String content =
                    result.path("content").asText("");

            String publishedDate =
                    result.path("published_date").asText("");

            if (publishedDate.isBlank()) {
                publishedDate =
                        result.path("publishedDate").asText("");
            }

            if (publishedDate.isBlank()) {
                publishedDate = "Not provided";
            }

            JsonNode scoreNode = result.path("score");

            String relevanceScore = scoreNode.isNumber()
                    ? String.format(
                            Locale.ROOT,
                            "%.3f",
                            scoreNode.asDouble()
                    )
                    : "Not provided";

            url = url.trim();

            if (url.isBlank() || content.isBlank()) {
                continue;
            }

            try {

                URI sourceUri = URI.create(url);

                String scheme = sourceUri.getScheme();

                if (scheme == null
                        || sourceUri.getHost() == null
                        || (!scheme.equalsIgnoreCase("https")
                        && !scheme.equalsIgnoreCase("http"))) {

                    continue;
                }

                String uniqueUrl = sourceUri.normalize()
                        .toString()
                        .replaceFirst("#.*$", "");

                if (!seenUrls.add(uniqueUrl)) {
                    continue;
                }

            } catch (IllegalArgumentException e) {

                continue;
            }

            if (content.isBlank()) {
                continue;
            }

            if (content.length() > 1800) {

                content = content.substring(0, 1800);
            }

            count++;

            searchResults
                    .append("SOURCE ")
                    .append(count)
                    .append(":\n")
                    .append("Title: ")
                    .append(title)
                    .append("\n")
                    .append("URL: ")
                    .append(url)
                    .append("\n")
                    .append("Publication date: ")
                    .append(publishedDate)
                    .append("\n")
                    .append("Search relevance score (not factual confidence): ")
                    .append(relevanceScore)
                    .append("\n")
                    .append("Content: ")
                    .append(content)
                    .append("\n\n");
        }

        System.out.println(
                "MAX: Internet search results received: "
                        + count
        );

        return searchResults.toString();
    }
}
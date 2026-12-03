package com.jarvis.agent.core;

import com.jarvis.agent.api.GeminiClient;
import com.jarvis.agent.api.WeatherService;
import com.jarvis.agent.service.WebSearchService;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class JarvisAgent {

    private final String agentName;
    private final GeminiClient geminiClient;
    private final WeatherService weatherService;
    private final WebSearchService webSearchService;

    private String lastWebSearchQuery = "";
    private String lastWebSearchAnswer = "";
    private long lastWebSearchTime = 0L;

    private static final long SEARCH_CONTEXT_TIMEOUT =
            600_000L;

    public JarvisAgent() {

        this.agentName = "Max";
        this.geminiClient = new GeminiClient();
        this.weatherService = new WeatherService();
        this.webSearchService = new WebSearchService();
    }

    public String getAgentName() {

        return agentName;
    }

    public String processMessage(String userMessage) {

        if (userMessage == null || userMessage.trim().isEmpty()) {

            return "Please enter a valid message.";
        }

        String message = userMessage.trim();

        String normalized =
                message.toLowerCase(Locale.ROOT);

        // Route explicit English memory commands directly
        // to GeminiClient's local memory validation.

        if (normalized.matches(
                "^(?:please\\s+)?remember(?:\\s|[,:]|$).*"
        )) {

            try {

                return geminiClient.sendMessage(message);

            } catch (InterruptedException e) {

                Thread.currentThread().interrupt();

                return "Request cancelled.";

            } catch (Exception e) {

                return "Sorry buddy, I couldn't process "
                        + "your memory request.";
            }
        }

        // Handle current date and time locally.
        String dateTimeResponse = handleDateTimeQuestion(message);

        if (dateTimeResponse != null) {

            System.out.println("MAX: Date/time handled locally.");

            return dateTimeResponse;
        }

        // Detect weather questions.

        String city = extractWeatherCity(message);

        if (city != null) {

            try {

                String weatherData =
                        weatherService.getCurrentWeather(city);

                return geminiClient.formatWeatherResponse(
                        message,
                        weatherData
                );

            } catch (InterruptedException e) {

                Thread.currentThread().interrupt();

                return "Request cancelled.";

            } catch (Exception e) {

                return "Sorry buddy, I couldn't retrieve or format "
                        + "the live weather. " + e.getMessage();
            }
        }

        // Fast routing for clearly identifiable stable questions.

        if (isFastConversation(message)) {

            System.out.println(
                    "MAX: Fast conversation route - skipping intent API."
            );

            long responseStart = System.nanoTime();

            try {

                String response =
                        geminiClient.sendMessage(message);

                long elapsed =
                        java.util.concurrent.TimeUnit.NANOSECONDS
                                .toMillis(
                                        System.nanoTime() - responseStart
                                );

                System.out.println(
                        "MAX: Fast text response ready in "
                                + elapsed + " ms"
                );

                return response;

            } catch (InterruptedException e) {

                Thread.currentThread().interrupt();

                return "Request cancelled.";

            } catch (Exception e) {

                System.out.println(
                        "MAX: Fast conversation failed: "
                                + e.getClass().getSimpleName()
                );

                return "Sorry buddy, I couldn't connect to Gemini. "
                        + "Please try again.";
            }
        }

        // Intelligent intent routing.

        boolean telugu = message.codePoints()
                .anyMatch(cp ->
                        cp >= 0x0C00 && cp <= 0x0C7F
                );

        String preparedQuery;

        try {

            boolean contextAvailable =
                    !lastWebSearchQuery.isBlank()
                    && System.currentTimeMillis()
                        - lastWebSearchTime
                        <= SEARCH_CONTEXT_TIMEOUT;

            String previousContext = contextAvailable
                    ? lastWebSearchQuery
                        + "\nPrevious search answer "
                        + "(context only, not verified evidence): "
                        + lastWebSearchAnswer
                    : "";

            if (!contextAvailable) {

                lastWebSearchQuery = "";
                lastWebSearchAnswer = "";
                lastWebSearchTime = 0L;
            }

            System.out.println(
                    "MAX: Analyzing user intention..."
            );

            preparedQuery =
                    geminiClient.prepareWebSearchQuery(
                            message,
                            previousContext
                    );

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();

            return "Request cancelled.";

        } catch (Exception e) {

            System.out.println(
                    "MAX: Intent classification failed: "
                            + e.getClass().getSimpleName()
            );

            return telugu
                    ? "Sorry buddy, mee question ni process cheyalekapoyanu. Please try again."
                    : "Sorry buddy, I couldn't determine your request. Please try again.";
        }

        if ("CLARIFICATION_REQUIRED".equals(preparedQuery)) {

            return telugu
                    ? "Buddy, \u0C2E\u0C40 \u0C2A\u0C4D\u0C30\u0C36\u0C4D\u0C28 \u0C2E\u0C30\u0C4B\u0C38\u0C3E\u0C30\u0C3F \u0C38\u0C4D\u0C2A\u0C37\u0C4D\u0C1F\u0C02\u0C17\u0C3E \u0C1A\u0C46\u0C2A\u0C4D\u0C2A\u0C02\u0C21\u0C3F."
                    : "Buddy, could you clarify your question?";
        }

        if ("GENERAL_CONVERSATION".equals(preparedQuery)) {

            System.out.println(
                    "MAX: Routing to normal conversation."
            );

            try {

                return geminiClient.sendMessage(message);

            } catch (InterruptedException e) {

                Thread.currentThread().interrupt();

                return "Request cancelled.";

            } catch (Exception e) {

                System.out.println(
                        "MAX: Conversation failed: "
                                + e.getClass().getSimpleName()
                );

                return "Sorry buddy, I couldn't connect to Gemini. "
                        + "Please try again.";
            }
        }

        // Internet search route.

        String searchStage = "configuration";

        try {

            if (!webSearchService.isAvailable()) {

                return rememberSearchFailure(
                        message,
                        preparedQuery,
                        "Buddy, Max supports internet search, "
                        + "but the search service is not configured."
                );
            }

            System.out.println(
                    "MAX: Routing to live internet search."
            );

            searchStage = "retrieval";

            String searchResults =
                    webSearchService.search(preparedQuery);

            if (searchResults == null
                    || searchResults.isBlank()) {

                String failureResponse = telugu
                        ? "Sorry buddy, \u0C38\u0C30\u0C48\u0C28 search results \u0C26\u0C4A\u0C30\u0C15\u0C32\u0C47\u0C26\u0C41."
                        : "Sorry buddy, I couldn't find relevant internet search results.";

                return rememberSearchFailure(
                        message,
                        preparedQuery,
                        failureResponse
                );
            }

            System.out.println(
                    "MAX: Retrieved internet sources:"
            );

            for (String line : searchResults.split("\\R")) {

                if (line.matches("SOURCE \\d+:")
                        || line.startsWith("Title: ")
                        || line.startsWith("URL: ")) {

                    System.out.println(line);
                }
            }

            searchStage = "formatting";

            String contextualQuestion =
                    preparedQuery.equals(message)
                    ? message
                    : message
                        + "\nResolved search topic: "
                        + preparedQuery;

            String searchResponse =
                    geminiClient.formatWebSearchResponse(
                            contextualQuestion,
                            searchResults
                    );

            if (searchResponse == null
                    || searchResponse.isBlank()) {

                return rememberSearchFailure(
                        message,
                        preparedQuery,
                        "Sorry buddy, I retrieved search results "
                        + "but couldn't prepare a reliable response."
                );
            }

            lastWebSearchQuery = preparedQuery;

            lastWebSearchAnswer =
                    searchResponse.length() > 3000
                    ? searchResponse.substring(0, 3000)
                    : searchResponse;

            lastWebSearchTime =
                    System.currentTimeMillis();

            geminiClient.rememberWebSearchExchange(
                    message,
                    searchResponse
            );

            return searchResponse;

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();

            return "Request cancelled.";

        } catch (Exception e) {

            System.out.println(
                    "MAX: Internet search failed during: "
                            + searchStage
            );

            System.out.println(
                    "MAX: Failure type: "
                            + e.getClass().getSimpleName()
            );

            String failureResponse;

            if ("formatting".equals(searchStage)) {

                failureResponse =
                        "Sorry buddy, I retrieved internet results "
                        + "but couldn't prepare a reliable answer. "
                        + "Please try again.";

            } else {

                String errorMessage =
                        e.getMessage() == null
                        ? ""
                        : e.getMessage().toLowerCase(Locale.ROOT);

                if (errorMessage.contains(
                        "connection unavailable")
                        || e instanceof java.net.ConnectException
                        || e instanceof java.net.http.HttpConnectTimeoutException) {

                    failureResponse = telugu
                            ? "Sorry buddy, Tavily search service ki connection establish cheyalekapoyanu. Idi temporary connection problem kavachu. Please try again."
                            : "Sorry buddy, I couldn't connect to "
                              + "the Tavily search service. "
                              + "This may be a temporary connection problem. "
                              + "Please try again.";

                } else if (errorMessage.contains(
                        "authentication failed")) {

                    failureResponse =
                            "Sorry buddy, Tavily authentication failed. "
                            + "The search configuration needs attention.";

                } else if (errorMessage.contains(
                        "credits or plan limit")) {

                    failureResponse =
                            "Sorry buddy, Tavily search credits "
                            + "or the plan limit have been reached.";

                } else if (errorMessage.contains(
                        "rate limit")) {

                    failureResponse =
                            "Sorry buddy, Tavily's rate limit "
                            + "has been reached. Please try again later.";

                } else {

                    failureResponse =
                            "Sorry buddy, the live internet search "
                            + "could not be completed. "
                            + "Please try again later.";
                }
            }

            return rememberSearchFailure(
                    message,
                    preparedQuery,
                    failureResponse
            );
        }
    }

    private boolean isFastConversation(String message) {

        String question = message
                .toLowerCase(Locale.ROOT)
                .replaceAll("[?!.,]+$", "")
                .replaceAll("\\s+", " ")
                .trim();

        question = question
                .replaceFirst(
                        "^(?:(?:hey|okay|ok|max|buddy|please)\\s+)+",
                        ""
                )
                .replaceFirst("\\s+(?:buddy|please)$", "")
                .trim();

        // Simple greetings.

        if (question.matches(
                "hi|hello|hey|good morning|good afternoon"
                + "|good evening|good night|thank you|thanks"
                + "|how are you"
        )) {

            return true;
        }

        // Stable assistant identity questions.

        if (question.matches(
                "what is your name|who are you"
                + "|what is my name"
                + "|what is my favourite editor"
                + "|what is my favorite editor"
        )) {

            return true;
        }

        // Telugu assistant identity questions.

        if (question.matches(
                "^(?:\u0C07\u0C2A\u0C4D\u0C2A\u0C41\u0C21\u0C41\\s+\u0C1A\u0C46\u0C2A\u0C4D\u0C2A\u0C41\\s+)?"
                + "\u0C28\u0C3E \u0C2A\u0C47\u0C30\u0C41\\s+"
                + "(?:\u0C0F\u0C02\u0C1F\u0C3F"
                + "|\u0C0F\u0C2E\u0C3F\u0C1F\u0C3F"
                + "|\u0C2A\u0C32\u0C41\u0C15\u0C41"
                + "|\u0C1A\u0C46\u0C2A\u0C4D\u0C2A\u0C41"
                + "|\u0C0F\u0C2E\u0C3F"
                + "|\u0C1A\u0C46\u0C2A\u0C4D\u0C2A\u0C02\u0C21\u0C3F)$"
        )) {

            return true;
        }

        // Only explicitly recognized stable technical topics.
        // Full-question matching prevents bypassing live searches.

        String technicalTopic =
                "(?:python|java|docker|kubernetes"
                + "|selenium|fastapi|django|flask"
                + "|sql|postgresql|mysql"
                + "|html|css|javascript"
                + "|git|github|maven"
                + "|oop|oops|oop concepts"
                + "|object oriented programming"
                + "|object-oriented programming"
                + "|encapsulation|inheritance"
                + "|polymorphism|abstraction"
                + "|rest api|rest apis|api|apis"
                + "|microservices|data structures"
                + "|algorithms|machine learning"
                + "|artificial intelligence"
                + "|deep learning|rag|llm|llms)";

        return question.matches(
                "(?:what is |what are |explain |define "
                + "|tell me about )"
                + technicalTopic
        );
    }

    private String rememberSearchFailure(
            String userMessage,
            String searchQuery,
            String failureResponse) {

        lastWebSearchQuery = searchQuery;

        lastWebSearchAnswer =
                "[SEARCH_FAILED] "
                + failureResponse;

        lastWebSearchTime =
                System.currentTimeMillis();

        geminiClient.rememberFailedSearchExchange(
                userMessage,
                failureResponse
        );

        System.out.println(
                "MAX: Failed search context retained."
        );

        return failureResponse;
    }

private String handleDateTimeQuestion(String message) {

        String normalized = message.toLowerCase(Locale.ROOT)
                .replaceAll("[\\p{Punct}\u0964]+", " ")
                .replaceAll("\\s+", " ")
                .trim();

        boolean telugu = message.codePoints()
                .anyMatch(cp -> cp >= 0x0C00 && cp <= 0x0C7F);

        String question = normalized
                .replaceFirst("^(?:(?:please|hey|max|so|now|buddy|i asked|i am asking|can you tell me|could you tell me|tell me)\\s+)+", "")
                .replaceFirst(" please$", "")
                .trim();

        boolean both = question.matches(
                "(?:(?:what is|what s) )?(?:the )?(?:current |today s )?date and time(?: now| today)?"
        ) || question.matches(
                "(?:\u0C07\u0C2A\u0C4D\u0C2A\u0C41\u0C21\u0C41 )?date and time(?: \u0C0E\u0C02\u0C24)?"
        );

        boolean date = question.matches(
                "(?:(?:what is|what s) )?(?:the )?(?:today s date|today date|current date|date today|date now|date)"
        ) || question.matches(
                "what is the date today"
        ) || question.matches(
                "(?:\u0C08 \u0C30\u0C4B\u0C1C\u0C41|\u0C08\u0C30\u0C4B\u0C1C\u0C41|today) (?:\u0C24\u0C47\u0C26\u0C40|date)(?: \u0C0E\u0C02\u0C24|\u0C0F\u0C02\u0C1F\u0C3F)?"
        );

        boolean time = question.matches(
                "(?:(?:what is|what s) )?(?:the )?(?:current time|time now|time|local time|time right now)"
        ) || question.matches(
                "what time is it(?: now| right now)?"
        ) || question.matches(
                "(?:\u0C07\u0C2A\u0C4D\u0C2A\u0C41\u0C21\u0C41 )?(?:\u0C1F\u0C48\u0C02|\u0C1F\u0C48\u0C2E\u0C4D|time|\u0C38\u0C2E\u0C2F\u0C02) (?:\u0C0E\u0C02\u0C24|\u0C0E\u0C02\u0C24\u0C2F\u0C3F\u0C02\u0C26\u0C3F|\u0C0F\u0C02\u0C1F\u0C3F)"
        );

        boolean day = question.matches(
                "(?:what|which) day is (?:it|today)(?: today)?"
        ) || question.matches(
                "(?:today s day|today day|current day|day today|day of the week)"
        ) || question.matches(
                "(?:\u0C08 \u0C30\u0C4B\u0C1C\u0C41|\u0C08\u0C30\u0C4B\u0C1C\u0C41) \u0C0F ?\u0C35\u0C3E\u0C30\u0C02"
        );


        if (!both && !date && !time && !day) {

            return null;
        }

        ZonedDateTime now = ZonedDateTime.now();

        Locale locale = telugu
                ? Locale.forLanguageTag("te-IN")
                : Locale.ENGLISH;

        String formattedDate = now.format(
                DateTimeFormatter.ofPattern(
                        "d MMMM uuuu", locale
                )
        );

        String formattedTime = now.format(
                DateTimeFormatter.ofPattern(
                        "h:mm a", Locale.ENGLISH
                )
        );

        String formattedDay = now.format(
                DateTimeFormatter.ofPattern(
                        "EEEE", locale
                )
        );

        if (both) {

            return telugu
                    ? "\u0C08 \u0C30\u0C4B\u0C1C\u0C41 " + formattedDate
                        + ". \u0C07\u0C2A\u0C4D\u0C2A\u0C41\u0C21\u0C41 time "
                        + formattedTime + ", buddy."
                    : "Today is " + formattedDay + ", "
                        + formattedDate + ". The current time is "
                        + formattedTime + ", buddy.";
        }

        if (date) {

            return telugu
                    ? "\u0C08 \u0C30\u0C4B\u0C1C\u0C41 \u0C24\u0C47\u0C26\u0C40 "
                        + formattedDate + ", buddy."
                    : "Today's date is " + formattedDate + ", buddy.";
        }

        if (time) {

            return telugu
                    ? "\u0C07\u0C2A\u0C4D\u0C2A\u0C41\u0C21\u0C41 time "
                        + formattedTime + ", buddy."
                    : "The current time is " + formattedTime + ", buddy.";
        }

        return telugu
                ? "\u0C08 \u0C30\u0C4B\u0C1C\u0C41 " + formattedDay + ", buddy."
                : "Today is " + formattedDay + ", buddy.";
    }

    private String extractWeatherCity(String message) {

        String lowerMessage = message.toLowerCase(Locale.ROOT);

        boolean isWeatherQuestion =
                lowerMessage.contains("weather")
                || lowerMessage.contains("temperature")
                || lowerMessage.contains("వాతావరణం")
                || lowerMessage.contains("టెంపరేచర్");

        if (!isWeatherQuestion) {

            return null;
        }

        // English weather patterns.

        Pattern englishPattern = Pattern.compile(
                "(?:weather|temperature)"
                + "\\s+(?:in|at|of)\\s+"
                + "([a-zA-Z][a-zA-Z ]*?)"
                + "(?:\\?|$|\\.|,)",
                Pattern.CASE_INSENSITIVE
        );

        Matcher matcher = englishPattern.matcher(message);

        if (matcher.find()) {

            return matcher.group(1).trim();
        }

        // Telugu-English mixed weather patterns.

        Pattern mixedPattern = Pattern.compile(
                "([a-zA-Z][a-zA-Z ]*?)"
                + "\\s+(?:lo\\s+)?"
                + "(?:weather|temperature)",
                Pattern.CASE_INSENSITIVE
        );

        matcher = mixedPattern.matcher(message);

        if (matcher.find()) {

            return matcher.group(1).trim();
        }

        return null;
    }
}
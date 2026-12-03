
package com.jarvis.agent.api;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

public class WeatherService {

    private final HttpClient httpClient;
    private final ObjectMapper mapper;

    public WeatherService() {
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();

        this.mapper = new ObjectMapper();
    }

    public String getCurrentWeather(String city) throws Exception {

        if (city == null || city.trim().isEmpty()) {
            return "Please tell me the city name.";
        }

        String encodedCity = URLEncoder.encode(
                city.trim(), StandardCharsets.UTF_8);

        // Step 1: Find city coordinates.
        String geoUrl =
                "https://geocoding-api.open-meteo.com/v1/search"
                + "?name=" + encodedCity
                + "&count=1&language=en&format=json"
                + "&countryCode=IN";

        HttpRequest geoRequest = HttpRequest.newBuilder()
                .uri(URI.create(geoUrl))
                .timeout(Duration.ofSeconds(20))
                .GET()
                .build();

        HttpResponse<String> geoResponse = httpClient.send(
                geoRequest,
                HttpResponse.BodyHandlers.ofString());

        if (geoResponse.statusCode() != 200) {
            throw new RuntimeException("City search failed.");
        }

        JsonNode geoData = mapper.readTree(geoResponse.body());
        JsonNode results = geoData.path("results");

        if (!results.isArray() || results.isEmpty()) {
            return "Sorry, I couldn't find " + city + ".";
        }

        JsonNode location = results.get(0);

        double latitude = location.path("latitude").asDouble();
        double longitude = location.path("longitude").asDouble();

        String cityName = location.path("name").asText(city);
        String region = location.path("admin1").asText("");

        // Step 2: Get current weather.
        String weatherUrl = String.format(
                Locale.ROOT,
                "https://api.open-meteo.com/v1/forecast"
                + "?latitude=%.5f&longitude=%.5f"
                + "&current=temperature_2m,"
                + "relative_humidity_2m,"
                + "apparent_temperature,"
                + "weather_code,"
                + "wind_speed_10m"
                + "&timezone=auto",
                latitude, longitude);

        HttpRequest weatherRequest = HttpRequest.newBuilder()
                .uri(URI.create(weatherUrl))
                .timeout(Duration.ofSeconds(20))
                .GET()
                .build();

        HttpResponse<String> weatherResponse = httpClient.send(
                weatherRequest,
                HttpResponse.BodyHandlers.ofString());

        if (weatherResponse.statusCode() != 200) {
            throw new RuntimeException("Weather service failed.");
        }

        JsonNode weatherData =
                mapper.readTree(weatherResponse.body());

        JsonNode current = weatherData.path("current");

        if (current.isMissingNode()) {
            return "Sorry, current weather data is unavailable.";
        }

        double temperature =
                current.path("temperature_2m").asDouble();

        double feelsLike =
                current.path("apparent_temperature").asDouble();

        int humidity =
                current.path("relative_humidity_2m").asInt();

        double windSpeed =
                current.path("wind_speed_10m").asDouble();

        int weatherCode =
                current.path("weather_code").asInt();

        String condition = getWeatherDescription(weatherCode);

        return String.format(
                Locale.ROOT,
                "Current weather in %s, %s: %s. "
                + "Temperature: %.1f degrees Celsius. "
                + "Feels like: %.1f degrees Celsius. "
                + "Humidity: %d percent. "
                + "Wind speed: %.1f km/h.",
                cityName,
                region,
                condition,
                temperature,
                feelsLike,
                humidity,
                windSpeed);
    }

    private String getWeatherDescription(int code) {

        return switch (code) {
            case 0 -> "Clear sky";
            case 1 -> "Mainly clear";
            case 2 -> "Partly cloudy";
            case 3 -> "Overcast";
            case 45, 48 -> "Foggy";
            case 51, 53, 55 -> "Drizzle";
            case 56, 57 -> "Freezing drizzle";
            case 61, 63, 65 -> "Rain";
            case 66, 67 -> "Freezing rain";
            case 71, 73, 75 -> "Snowfall";
            case 77 -> "Snow grains";
            case 80, 81, 82 -> "Rain showers";
            case 85, 86 -> "Snow showers";
            case 95 -> "Thunderstorm";
            case 96, 99 -> "Thunderstorm with hail";
            default -> "Weather conditions unavailable";
        };
    }
}

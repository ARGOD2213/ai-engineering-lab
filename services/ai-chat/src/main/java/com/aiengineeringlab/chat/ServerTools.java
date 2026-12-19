package com.aiengineeringlab.chat;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/**
 * Day 8: two tools the model can ask us to run.
 *
 * A tool is a normal Java method with {@code @Tool}. Spring AI reads the method name, the description and the
 * parameters, and sends them to the model as a "menu". The model never runs this code: it can only reply
 * "please call getServerTime", and Spring AI runs the method and sends the result back.
 *
 * The System.out lines are on purpose: if a line prints, the model really asked for that tool and did not guess.
 */
class ServerTools {

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'IST'");

    @Tool(description = "Current date and time on the server, in India time (IST)")
    String getServerTime() {
        String now = ZonedDateTime.now(INDIA).format(FORMAT);
        System.out.println("[tool] getServerTime() -> " + now);
        return now;
    }

    @Tool(description = "Weather for a city. Practice data only: always the same fake answer")
    String getWeather(@ToolParam(description = "City name, for example Hyderabad") String city) {
        String weather = city + ": 28 C, clear sky (fake practice data)";
        System.out.println("[tool] getWeather(" + city + ") -> " + weather);
        return weather;
    }
}

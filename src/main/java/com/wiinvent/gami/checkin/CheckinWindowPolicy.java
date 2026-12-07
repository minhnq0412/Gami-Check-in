package com.wiinvent.gami.checkin;

import com.wiinvent.gami.config.CheckinProperties;
import java.time.LocalTime;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Check-in windows such as 09:00-11:00, each half-open: start inclusive, end exclusive. */
@Component
public class CheckinWindowPolicy {

    private final List<Window> windows;
    private final String label;

    public CheckinWindowPolicy(CheckinProperties props) {
        this.windows = props.windows().stream().map(Window::parse).toList();
        this.label = "Khung giờ điểm danh: " + windows.stream().map(Window::shortLabel)
                .collect(Collectors.joining(" và "));
    }

    public boolean isOpen(LocalTime time) {
        return windows.stream().anyMatch(w -> w.contains(time));
    }

    public List<String> windows() {
        return windows.stream().map(Window::toString).toList();
    }

    public String label() {
        return label;
    }

    record Window(LocalTime start, LocalTime end) {

        static Window parse(String spec) {
            String[] parts = spec.split("-");
            if (parts.length != 2) {
                throw new IllegalArgumentException("Invalid check-in window: " + spec);
            }
            Window window = new Window(LocalTime.parse(parts[0].trim()), LocalTime.parse(parts[1].trim()));
            if (!window.start.isBefore(window.end)) {
                throw new IllegalArgumentException("Window start must be before end: " + spec);
            }
            return window;
        }

        boolean contains(LocalTime time) {
            return !time.isBefore(start) && time.isBefore(end);
        }

        String shortLabel() {
            return hour(start) + "-" + hour(end);
        }

        private static String hour(LocalTime t) {
            return t.getMinute() == 0 ? t.getHour() + "h" : t.getHour() + "h" + String.format("%02d", t.getMinute());
        }

        @Override
        public String toString() {
            return start + "-" + end;
        }
    }
}

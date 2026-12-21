package io.github.moutasemqassas.ticketstorm.catalog.seed;

import io.github.moutasemqassas.ticketstorm.catalog.CreateEventCommand.SeatPosition;

import java.util.ArrayList;
import java.util.List;

final class SeatsGenerator {

    private static final List<String> SECTIONS = List.of("VIP", "NORTH", "SOUTH", "EAST", "WEST");
    private static final int ROWS_PER_SECTION = 10;
    private static final int SEATS_PER_ROW = 10;

    private SeatsGenerator() {
    }

    /** The standard seeded venue: 5 sections x 10 rows x 10 seats = 500 seats. */
    static List<SeatPosition> standardLayout() {
        return generateSeats(SECTIONS, ROWS_PER_SECTION, SEATS_PER_ROW);
    }

    static List<SeatPosition> generateSeats(List<String> sections, int rowsPerSection, int seatsPerRow) {
        List<SeatPosition> seats = new ArrayList<>(sections.size() * rowsPerSection * seatsPerRow);
        for (String section : sections) {
            for (int r = 0; r < rowsPerSection; r++) {
                String row = String.valueOf((char) ('A' + r));
                for (int num = 1; num <= seatsPerRow; num++) {
                    seats.add(new SeatPosition(section, row, String.valueOf(num)));
                }
            }
        }
        return seats;
    }
}

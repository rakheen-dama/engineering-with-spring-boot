package com.engineeringwithspringboot.contention.seats;

import org.springframework.jdbc.core.RowMapper;

/** A seat row as the strategies see it. */
public record SeatRef(long id, String row, int number) {

    public static final RowMapper<SeatRef> MAPPER =
            (rs, rowNum) -> new SeatRef(rs.getLong("id"), rs.getString("row_label"), rs.getInt("seat_number"));

    public String label() {
        return row + number;
    }
}

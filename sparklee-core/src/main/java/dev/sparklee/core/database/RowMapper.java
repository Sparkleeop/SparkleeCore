package dev.sparklee.core.database;

import java.sql.ResultSet;
import java.sql.SQLException;

/** Maps the current row of a result set to a value. May throw {@link SQLException}. */
@FunctionalInterface
public interface RowMapper<T> {

    T map(ResultSet resultSet) throws SQLException;
}

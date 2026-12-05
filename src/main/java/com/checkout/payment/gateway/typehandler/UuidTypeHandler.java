package com.checkout.payment.gateway.typehandler;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedTypes;

/**
 * MyBatis type handler that maps UUID values to database strings.
 */
@MappedTypes(UUID.class)
public class UuidTypeHandler extends BaseTypeHandler<UUID> {

  /**
   * Writes a UUID to a prepared statement.
   *
   * @param ps the prepared statement
   * @param i the parameter index
   * @param parameter the UUID
   * @param jdbcType the JDBC type
   * @throws SQLException when the parameter cannot be set
   */
  @Override
  public void setNonNullParameter(PreparedStatement ps, int i, UUID parameter, JdbcType jdbcType)
      throws SQLException {
    ps.setString(i, parameter.toString());
  }

  /**
   * Reads a UUID from a result set column.
   *
   * @param rs the result set
   * @param columnName the column name
   * @return the UUID
   * @throws SQLException when the column cannot be read
   */
  @Override
  public UUID getNullableResult(ResultSet rs, String columnName) throws SQLException {
    return parse(rs.getString(columnName));
  }

  /**
   * Reads a UUID from a result set column index.
   *
   * @param rs the result set
   * @param columnIndex the column index
   * @return the UUID
   * @throws SQLException when the column cannot be read
   */
  @Override
  public UUID getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
    return parse(rs.getString(columnIndex));
  }

  /**
   * Reads a UUID from a callable statement result.
   *
   * @param cs the callable statement
   * @param columnIndex the column index
   * @return the UUID
   * @throws SQLException when the column cannot be read
   */
  @Override
  public UUID getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
    return parse(cs.getString(columnIndex));
  }

  /**
   * Parses a stored value into a UUID.
   *
   * @param value the stored value
   * @return the UUID or null when the value is null
   */
  private UUID parse(String value) {
    return value == null ? null : UUID.fromString(value);
  }
}

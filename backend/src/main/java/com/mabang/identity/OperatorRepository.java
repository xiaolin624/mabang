package com.mabang.identity;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class OperatorRepository {

    private final JdbcTemplate jdbc;

    public OperatorRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final String SELECT = """
            SELECT operator_id, display_name, role_code, job_title
            FROM demo_operators
            """;

    public List<DemoOperator> findAll() {
        return jdbc.query(SELECT + " ORDER BY display_order", (rs, rowNum) -> map(rs));
    }

    public Optional<DemoOperator> findById(String operatorId) {
        return jdbc.query(SELECT + " WHERE operator_id = ?", (rs, rowNum) -> map(rs), operatorId)
                .stream()
                .findFirst();
    }

    private static DemoOperator map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new DemoOperator(
                rs.getString("operator_id"),
                rs.getString("display_name"),
                Role.fromCode(rs.getString("role_code")),
                rs.getString("job_title"));
    }
}

package com.migration;

import com.security.FieldCipher;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

// encrypts users address + phone that were saved as plaintext before step 3.
// java and not sql, because sql cant call our cipher and doesnt have the key.
//
// @Component so spring injects FieldCipher. spring boot gives JavaMigration beans to flyway.
// its in com.migration and not db.migration on purpose: flyway scans db.migration itself and would
// try to create the class with no-args constructor, then cipher is missing.
// flyway takes version 10 from the class name, so the name must stay V10__...
//
// flyway runs this in one transaction with the migration history row. if one row fails, nothing is saved.
@Component
public class V10__encrypt_user_pii extends BaseJavaMigration {

    private final FieldCipher cipher;

    public V10__encrypt_user_pii(FieldCipher cipher) {
        this.cipher = cipher;
    }

    @Override
    public void migrate(Context context) throws SQLException {
        Connection connection = context.getConnection();
        String select = "SELECT user_id, phone, street, postal_code, city FROM users";
        String update = "UPDATE users SET phone = ?, street = ?, postal_code = ?, city = ? WHERE user_id = ?";

        try (PreparedStatement read = connection.prepareStatement(select);
             ResultSet rows = read.executeQuery();
             PreparedStatement write = connection.prepareStatement(update)) {

            while (rows.next()) {
                write.setString(1, encrypt(rows.getString("phone")));
                write.setString(2, encrypt(rows.getString("street")));
                write.setString(3, encrypt(rows.getString("postal_code")));
                write.setString(4, encrypt(rows.getString("city")));
                write.setLong(5, rows.getLong("user_id"));
                write.addBatch(); // send all updates together, not one round trip per user
            }
            write.executeBatch();
        }
    }

    // null stays null (cipher does it). already "v1:" means encrypted, dont encrypt twice
    private String encrypt(String value) {
        if (value != null && value.startsWith("v1:")) {
            return value;
        }
        return cipher.encrypt(value);
    }
}

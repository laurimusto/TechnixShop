package com.security;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import org.springframework.stereotype.Component;

// connects jpa to FieldCipher. entity field has plaintext, db column has "v1:..." ciphertext.
// used only on fields marked @Convert(converter = EncryptedStringConverter.class).
// autoApply stays false, otherwise every String in the app (product names, emails) would get encrypted.
//
// @Component so spring creates it and can inject FieldCipher. spring boot lets hibernate
// get converters from spring, so constructor injection works here.
@Component
@Converter
public class EncryptedStringConverter implements AttributeConverter<String, String> {

    private final FieldCipher cipher;

    public EncryptedStringConverter(FieldCipher cipher) {
        this.cipher = cipher;
    }

    // hibernate calls this on write (insert/update)
    @Override
    public String convertToDatabaseColumn(String attribute) {
        return cipher.encrypt(attribute); // null handled inside cipher
    }

    // hibernate calls this on read, when it builds the entity from a row
    @Override
    public String convertToEntityAttribute(String dbData) {
        return cipher.decrypt(dbData);
    }
}

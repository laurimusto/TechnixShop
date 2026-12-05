package com.security;

// encrypts single db fields (encryption at rest).
// converter uses this interface and not AES directly, so i can swap the algorithm or mock it in tests.
public interface FieldCipher {

    // null stays null. otherwise returns "v1:<base64>", different every time because of random iv
    String encrypt(String plaintext);

    // null stays null. throws if prefix is wrong, data was changed or key is different
    String decrypt(String stored);
}

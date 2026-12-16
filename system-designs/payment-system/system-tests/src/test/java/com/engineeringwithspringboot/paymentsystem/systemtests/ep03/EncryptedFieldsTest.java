package com.engineeringwithspringboot.paymentsystem.systemtests.ep03;

/** The iframe encrypts the card with card-vault's public key: every hop before the vault carries ciphertext. */
class EncryptedFieldsTest extends CardDataContract {

    @Override
    protected String checkout() {
        return "encrypted-fields";
    }
}

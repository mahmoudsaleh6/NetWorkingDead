package com.csen503.storage;

class InMemoryMessageStoreTest extends MessageStoreContractTest {
    @Override
    MessageStore newStore() {
        return new InMemoryMessageStore();
    }
}

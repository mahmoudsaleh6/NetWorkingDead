package com.csen503.reliability;

import com.csen503.model.Message;
import com.csen503.routing.MessageRouter;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Fake MessageRouter recording every routed message in order. */
class FakeRouter implements MessageRouter {
    final List<Message> routed = new CopyOnWriteArrayList<>();
    volatile RuntimeException failWith;

    @Override
    public void route(Message stored) {
        if (failWith != null) throw failWith;
        routed.add(stored);
    }
}

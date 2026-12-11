package com.engineeringwithspringboot.consistenthashing.placement;

import java.util.List;
import org.springframework.stereotype.Component;

/** Episode 1 ❌: {@code hash(key) % N}. Change N and almost every key gets a new owner. */
@Component("modulo")
public class Modulo implements Placement {

    @Override
    public Layout layout(List<String> members) {
        return new ModuloLayout(List.copyOf(members));
    }

    record ModuloLayout(List<String> members) implements Layout {

        @Override
        public String owner(String key) {
            return members.get((int) Long.remainderUnsigned(Hashes.hash64(key), members.size()));
        }

        @Override
        public int routingEntries() {
            return members.size();
        }
    }
}

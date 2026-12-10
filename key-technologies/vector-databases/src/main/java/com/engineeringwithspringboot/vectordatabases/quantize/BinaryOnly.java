package com.engineeringwithspringboot.vectordatabases.quantize;

import com.engineeringwithspringboot.vectordatabases.db.Query;
import org.springframework.stereotype.Component;

/**
 * ❌ Rank by Hamming distance between the bits and stop there. One bit per dimension throws away how far each value
 * is from zero; many points tie at the same Hamming distance, and the true nearest often loses the tie.
 */
@Component("binary-only")
class BinaryOnly implements CompactSearch {

    @Override
    public Query nearest(String vector, int k) {
        return Query.of("""
                SELECT id FROM points
                ORDER BY binary_quantize(embedding)::bit(384) <~> binary_quantize(?::vector)
                LIMIT ?""", vector, k);
    }
}

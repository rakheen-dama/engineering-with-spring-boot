-- Episode 9: binary quantization. binary_quantize() keeps one bit per dimension (1 if positive), so a 384-float vector
-- (1,536 bytes) becomes 384 bits (48 bytes), and Hamming distance (<~>) compares two of them with XOR and a popcount.
-- An expression index: the table keeps the full vectors, the HNSW graph is built over the bits.
CREATE INDEX points_embedding_bq ON points
    USING hnsw ((binary_quantize(embedding)::bit(384)) bit_hamming_ops) WITH (m = 16, ef_construction = 128);

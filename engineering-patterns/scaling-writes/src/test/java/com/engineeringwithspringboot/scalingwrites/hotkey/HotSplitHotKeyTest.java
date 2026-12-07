package com.engineeringwithspringboot.scalingwrites.hotkey;

import com.engineeringwithspringboot.scalingwrites.kafka.Topics;

class HotSplitHotKeyTest extends HotKeyContractTest {

    @Override
    protected String strategyKey() {
        return "hot-split";
    }

    @Override
    protected String topic() {
        return Topics.HOT_SPLIT;
    }
}

package com.engineeringwithspringboot.kafka.parcels;

import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

/**
 * One scan of one parcel: the event every episode produces.
 *
 * @param eventId    unique per scan, so a consumer can recognise a redelivery
 * @param parcelId   the tracking number
 * @param merchantId the shop that sent the parcel
 * @param seq        position in the journey: 1 = picked up ... 4 = delivered
 */
public record ParcelScan(String eventId, String parcelId, String merchantId, int seq, Status status) {

    public static ParcelScan of(String parcelId, String merchantId, Status status) {
        return new ParcelScan(UUID.randomUUID().toString(), parcelId, merchantId, status.ordinal() + 1, status);
    }

    public String toJson() {
        return JsonMapper.shared().writeValueAsString(this);
    }

    public static ParcelScan fromJson(String json) {
        return JsonMapper.shared().readValue(json, ParcelScan.class);
    }
}

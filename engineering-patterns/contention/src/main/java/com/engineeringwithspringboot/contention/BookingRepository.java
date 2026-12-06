package com.engineeringwithspringboot.contention;

import org.springframework.data.jpa.repository.JpaRepository;

public interface BookingRepository extends JpaRepository<Booking, Long> {

    long countByEventId(Long eventId);

    long countByEventIdAndUserId(Long eventId, String userId);
}

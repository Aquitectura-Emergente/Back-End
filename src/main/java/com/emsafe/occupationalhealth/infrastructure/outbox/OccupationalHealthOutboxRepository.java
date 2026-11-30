package com.emsafe.occupationalhealth.infrastructure.outbox;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface OccupationalHealthOutboxRepository extends JpaRepository<OccupationalHealthOutboxEvent, String> {

    List<OccupationalHealthOutboxEvent> findByPublishedAtIsNullOrderByOccurredAtAsc(Pageable page);
}

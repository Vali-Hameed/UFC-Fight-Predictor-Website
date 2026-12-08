package com.valihameed.ufcfightpredictor.events;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.valihameed.ufcfightpredictor.models.Event;
import com.valihameed.ufcfightpredictor.repository.EventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class EventService {
    private final EventRepository eventRepository;

    private final Cache<String, List<Event>> allEventsCache = Caffeine.newBuilder()
            .expireAfterWrite(2, TimeUnit.MINUTES)
            .maximumSize(1)
            .build();

    public void invalidateCache() {
        allEventsCache.invalidateAll();
    }

    public List<Event> listAll() {
        List<Event> cached = allEventsCache.getIfPresent("ALL");
        if (cached != null) {
            return cached;
        }
        List<Event> events = eventRepository.findAll();
        if (events != null && !events.isEmpty()) {
            allEventsCache.put("ALL", List.copyOf(events));
        }
        return events;
    }

    public Page<Event> getArchivedEvents(Pageable pageable, List<Long> excludeIds) {
        java.time.OffsetDateTime now = java.time.OffsetDateTime.now();
        if (excludeIds != null && !excludeIds.isEmpty()) {
            return eventRepository.findAllByEventDateBeforeAndIdNotInOrderByEventDateDesc(now, excludeIds, pageable);
        }
        return eventRepository.findAllByEventDateBeforeOrderByEventDateDesc(now, pageable);
    }

    public Optional<Event> findById(Long id) { return eventRepository.findById(id); }

    public Event create(Event event) {
        Event saved = eventRepository.save(event);
        invalidateCache();
        return saved;
    }

    public Event update(Long id, Event updated) {
        return eventRepository.findById(id).map(e -> {
            e.setName(updated.getName());
            e.setEventDate(updated.getEventDate());
            e.setLocation(updated.getLocation());
            e.setStatus(updated.getStatus());
            Event saved = eventRepository.save(e);
            invalidateCache();
            return saved;
        }).orElseThrow(() -> new RuntimeException("Event not found"));
    }

    public void delete(Long id) {
        eventRepository.deleteById(id);
        invalidateCache();
    }
}

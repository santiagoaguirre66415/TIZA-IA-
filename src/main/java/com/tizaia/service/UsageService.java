package com.tizaia.service;

import com.tizaia.model.AppUser;
import com.tizaia.model.Message.Author;
import com.tizaia.repository.MessageRepository;
import com.tizaia.repository.UserRepository;
import com.tizaia.service.Dto.DayCount;
import com.tizaia.service.Dto.UsageView;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Resumen de uso para el administrador: sirve para fijar precios y cupos con datos. No lee el contenido de las consultas. */
@Service
public class UsageService {

    private static final ZoneId ZONE = ZoneId.of("America/Bogota");

    private final MessageRepository messages;
    private final UserRepository users;

    public UsageService(MessageRepository messages, UserRepository users) {
        this.messages = messages;
        this.users = users;
    }

    @Transactional(readOnly = true)
    public UsageView summary() {
        Instant since = Instant.now().minus(30, ChronoUnit.DAYS);
        List<Instant> times = messages.times(Author.MODEL, since);
        Map<LocalDate, Long> perDay = new TreeMap<>();
        LocalDate today = LocalDate.now(ZONE);
        for (int i = 29; i >= 0; i--) perDay.put(today.minusDays(i), 0L); // los días sin consultas también aparecen
        for (Instant t : times) perDay.merge(t.atZone(ZONE).toLocalDate(), 1L, Long::sum);
        List<DayCount> daily = perDay.entrySet().stream().filter(e -> !e.getKey().isBefore(today.minusDays(29)))
                .map(e -> new DayCount(e.getKey().toString(), e.getValue())).toList();

        Map<String, Long> plans = new LinkedHashMap<>();
        for (Object[] row : users.activePlanCounts(com.tizaia.model.Plan.NONE, Instant.now().minus(AppUser.grace()))) {
            plans.put((String) row[0], ((Number) row[1]).longValue());
        }

        return new UsageView(daily, times.size(), messages.distinctUsers(Author.USER, since), users.count(),
                messages.countByFeedback((short) 1), messages.countByFeedback((short) -1), plans);
    }
}
package com.equio.backend.transactions.services;

import com.equio.backend.transactions.entities.Category;
import com.equio.backend.transactions.entities.Movement;
import com.equio.backend.transactions.entities.enums.MovementType;
import com.equio.backend.transactions.entities.enums.MovementSource;
import com.equio.backend.transactions.repositories.MovementRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class MovementQueryService {

    private final MovementRepository movementRepository;

    public MovementQueryService(MovementRepository movementRepository) {
        this.movementRepository = movementRepository;
    }

    @Transactional(readOnly = true)
    public BigDecimal sumByType(
            Long userId,
            MovementType type,
            LocalDateTime start,
            LocalDateTime end
    ) {
        return defaultZero(movementRepository.sumAmountByUserIdAndTypeAndDateBetween(
                userId, type, start, end));
    }

    @Transactional(readOnly = true)
    public BigDecimal sumExpensesByCategory(
            Long userId,
            Long categoryId,
            LocalDateTime start,
            LocalDateTime end
    ) {
        return defaultZero(movementRepository.sumExpenseByUserIdAndCategoryIdAndDateBetween(
                userId, categoryId, start, end));
    }

    @Transactional(readOnly = true)
    public long countByPeriod(Long userId, LocalDateTime start, LocalDateTime end) {
        return movementRepository.countByUserIdAndDateBetween(userId, start, end);
    }

    @Transactional(readOnly = true)
    public List<MovementSnapshot> findByPeriod(Long userId, LocalDateTime start, LocalDateTime end) {
        return movementRepository.findByUserIdAndDateBetweenOrderByDateDesc(userId, start, end).stream()
                .map(this::toSnapshot)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<CategoryExpenseSnapshot> findExpenseCategoriesByPeriod(
            Long userId,
            LocalDateTime start,
            LocalDateTime end
    ) {
        return movementRepository.findExpenseCategoriesByUserIdAndDateBetween(
                userId, start, end, Pageable.unpaged()).stream()
                .map(row -> {
                    Category category = (Category) row[0];
                    return new CategoryExpenseSnapshot(
                            category != null ? category.getName() : null,
                            category != null ? category.getColor() : null,
                            category != null ? category.getIcon() : null,
                            (BigDecimal) row[1]);
                })
                .toList();
    }

    private MovementSnapshot toSnapshot(Movement movement) {
        Category category = movement.getCategory();
        return new MovementSnapshot(
                movement.getId(),
                movement.getAmount(),
                movement.getType(),
                movement.getDescription(),
                movement.getDate(),
                category != null ? category.getId() : null,
                category != null ? category.getName() : "Uncategorized",
                category != null ? category.getColor() : "#a1a1aa",
                category != null ? category.getIcon() : null,
                movement.getSource(), movement.getSourceGoalId(), movement.getSourceGoalName()
        );
    }

    private BigDecimal defaultZero(BigDecimal value) {
        return value != null ? value : BigDecimal.ZERO;
    }

    public record MovementSnapshot(
            Long id,
            BigDecimal amount,
            MovementType type,
            String description,
            LocalDateTime date,
            Long categoryId,
            String categoryName,
            String categoryColor,
            String categoryIcon,
            MovementSource source,
            Long sourceGoalId,
            String sourceGoalName
    ) {
        public MovementSnapshot(Long id, BigDecimal amount, MovementType type, String description,
                                LocalDateTime date, Long categoryId, String categoryName,
                                String categoryColor, String categoryIcon) {
            this(id, amount, type, description, date, categoryId, categoryName, categoryColor,
                    categoryIcon, MovementSource.MANUAL, null, null);
        }
    }

    @Transactional(readOnly = true)
    public List<RadarExpenseRow> findRadarExpenses(
            Long userId,
            LocalDateTime startInclusive,
            LocalDateTime endExclusive,
            LocalDateTime beforeDate,
            Long beforeId,
            int limit
    ) {
        if (limit < 1 || limit > 2001) {
            throw new IllegalArgumentException("Radar query limit must be between 1 and 2001");
        }
        var page = PageRequest.of(0, limit);
        List<Object[]> rows = beforeDate == null
                ? movementRepository.findRadarExpenseProjections(userId, startInclusive, endExclusive, page)
                : movementRepository.findRadarExpenseProjectionsBefore(
                        userId, startInclusive, endExclusive, beforeDate, beforeId, page);
        return rows.stream().map(MovementQueryService::toRadarRow).toList();
    }

    @Transactional(readOnly = true)
    public Map<Long, RadarExpenseRow> findRadarMovementsByIds(Long userId, Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, RadarExpenseRow> byId = new LinkedHashMap<>();
        for (Object[] row : movementRepository.findRadarMovementProjectionsByIds(userId, ids)) {
            RadarExpenseRow mapped = toRadarRow(row);
            byId.put(mapped.id(), mapped);
        }
        return byId;
    }

    private static RadarExpenseRow toRadarRow(Object[] row) {
        return new RadarExpenseRow(
                (Long) row[0],
                ((Number) row[1]).longValue(),
                (LocalDateTime) row[2],
                (BigDecimal) row[3],
                (MovementType) row[4],
                (MovementSource) row[5],
                (String) row[6],
                (Long) row[7],
                (String) row[8]
        );
    }

    public record RadarExpenseRow(
            Long id,
            long version,
            LocalDateTime date,
            BigDecimal amount,
            MovementType type,
            MovementSource source,
            String description,
            Long categoryId,
            String categoryName
    ) {
    }

    public record CategoryExpenseSnapshot(
            String categoryName,
            String categoryColor,
            String categoryIcon,
            BigDecimal totalSpent
    ) {
    }
}

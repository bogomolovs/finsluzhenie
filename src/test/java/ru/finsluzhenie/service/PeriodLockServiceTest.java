package ru.finsluzhenie.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.finsluzhenie.config.ServiceTools;
import ru.finsluzhenie.model.ClosedPeriod;
import ru.finsluzhenie.repository.ClosedPeriodRepository;
import ru.finsluzhenie.repository.SystemSettingRepository;

import java.time.LocalDate;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Модульные (Unit) тесты для сервиса {@link PeriodLockService}.
 * <p>
 * Проверяют бизнес-правила закрытия расчётных периодов (кварталов):
 * добавление интервалов, запрет пересекающихся периодов, блокировку операций внутри
 * закрытого интервала, разрешение операций на открытых датах и снятие блокировки.
 */
@ExtendWith(MockitoExtension.class)
class PeriodLockServiceTest {

    // «Муляжи» (Mock) зависимостей — работают в памяти без обращения к реальной БД SQLite
    @Mock
    private SystemSettingRepository settingRepo;

    @Mock
    private ClosedPeriodRepository closedPeriodRepo;

    @Mock
    private ServiceTools serviceTools;

    // Тестируемый сервис, в который Mockito автоматически подставит созданные выше «муляжи»
    @InjectMocks
    private PeriodLockService periodLockService;

    private LocalDate q1Start;
    private LocalDate q1End;

    @BeforeEach
    void setUp() {
        // Подготовка общих тестовых данных: I квартал 2026 года (01.01.2026 — 31.03.2026)
        q1Start = LocalDate.of(2026, 1, 1);
        q1End = LocalDate.of(2026, 3, 31);
    }

    @Test
    @DisplayName("1. Успешное закрытие I квартала 2026 года")
    void shouldAddClosedQuarterSuccessfully() {
        // Arrange: пересекающихся периодов в базе нет
        when(closedPeriodRepo.existsOverlappingPeriod(q1Start, q1End)).thenReturn(false);

        // Act: закрываем I квартал
        String resultMessage = periodLockService.addClosedPeriod(q1Start, q1End, "I квартал 2026");

        // Assert: проверяем, что метод save() вызвался 1 раз и вернулось корректное сообщение
        verify(closedPeriodRepo, times(1)).save(any(ClosedPeriod.class));
        assertTrue(resultMessage.contains("01.01.2026 — 31.03.2026"));
        assertTrue(resultMessage.contains("I квартал 2026"));
    }

    @Test
    @DisplayName("2. Запрет закрытия, если дата начала позже даты окончания")
    void shouldThrowExceptionWhenStartDateAfterEndDate() {
        // Act & Assert: пытаемся закрыть интервал с 31 марта по 1 января
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                periodLockService.addClosedPeriod(q1End, q1Start, "Некорректный период")
        );

        assertEquals("Дата начала периода не может быть позже даты окончания!", ex.getMessage());
        // Убеждаемся, что в базу ничего не сохранялось
        verify(closedPeriodRepo, never()).save(any());
    }

    @Test
    @DisplayName("3. Запрет добавления пересекающегося периода")
    void shouldThrowExceptionWhenPeriodOverlapsExisting() {
        // Arrange: имитируем, что период с 15 марта по 15 апреля пересекается с уже закрытым I кварталом
        LocalDate overlapStart = LocalDate.of(2026, 3, 15);
        LocalDate overlapEnd = LocalDate.of(2026, 4, 15);
        when(closedPeriodRepo.existsOverlappingPeriod(overlapStart, overlapEnd)).thenReturn(true);

        // Act & Assert
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                periodLockService.addClosedPeriod(overlapStart, overlapEnd, "Пересечение")
        );

        assertEquals("Указанный интервал пересекается с уже закрытым периодом!", ex.getMessage());
        verify(closedPeriodRepo, never()).save(any());
    }

    @Test
    @DisplayName("4. Запрет проведения операции на граничную дату закрытого квартала (31.03.2026)")
    void shouldRejectOperationInsideClosedQuarter() {
        // Arrange: дата 31.03.2026 входит в закрытый I квартал
        LocalDate boundaryDate = LocalDate.of(2026, 3, 31);
        ClosedPeriod closedQ1 = new ClosedPeriod(q1Start, q1End, "I квартал 2026");

        when(closedPeriodRepo.isDateInClosedPeriod(boundaryDate)).thenReturn(true);
        when(closedPeriodRepo.findFirstMatchingPeriod(boundaryDate)).thenReturn(Optional.of(closedQ1));

        // Act & Assert: попытка провести операцию 31 марта должна быть отклонена с указанием периода
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                periodLockService.validateDateAllowed(boundaryDate)
        );

        assertTrue(ex.getMessage().contains("31.03.2026"));
        assertTrue(ex.getMessage().contains("01.01.2026 — 31.03.2026"));
    }

    @Test
    @DisplayName("5. Разрешение операции на первый день следующего открытого квартала (01.04.2026)")
    void shouldAllowOperationInOpenQuarter() {
        // Arrange: 1 апреля 2026 (начало II квартала) не входит в закрытые интервалы
        LocalDate openDate = LocalDate.of(2026, 4, 1);
        when(closedPeriodRepo.isDateInClosedPeriod(openDate)).thenReturn(false);

        // Act & Assert: исключений быть не должно
        assertDoesNotThrow(() -> periodLockService.validateDateAllowed(openDate));
    }

    @Test
    @DisplayName("6. Открытие (удаление) закрытого периода по ID")
    void shouldDeleteClosedPeriodWhenExists() {
        // Arrange
        ClosedPeriod closedQ1 = new ClosedPeriod(q1Start, q1End, "I квартал 2026");
        closedQ1.setId(10L);
        when(closedPeriodRepo.findById(10L)).thenReturn(Optional.of(closedQ1));

        // Act
        boolean deleted = periodLockService.deleteClosedPeriod(10L);

        // Assert
        assertTrue(deleted);
        verify(closedPeriodRepo, times(1)).delete(closedQ1);
    }
}

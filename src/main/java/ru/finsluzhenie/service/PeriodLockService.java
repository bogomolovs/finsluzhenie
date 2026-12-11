package ru.finsluzhenie.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.finsluzhenie.config.DataInitializer;
import ru.finsluzhenie.config.ServiceTools;
import ru.finsluzhenie.model.ClosedPeriod;
import ru.finsluzhenie.model.SystemSetting;
import ru.finsluzhenie.repository.ClosedPeriodRepository;
import ru.finsluzhenie.repository.SystemSettingRepository;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;

/**
 * Сервис регламентного закрытия расчётных периодов и контроля совместимости схемы БД.
 * Отвечает за:
 * - добавление и удаление закрытых интервалов дат (кварталов, месяцев, произвольных периодов);
 * - проверку дат операций (запрет закрытых интервалов и будущих дат);
 * - сверку фактической версии схемы БД с ожидаемой версией ПО.
 */
@Service
public class PeriodLockService {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private final SystemSettingRepository settingRepo;
    private final ClosedPeriodRepository closedPeriodRepo;
    private final ServiceTools serviceTools;

    public PeriodLockService(SystemSettingRepository settingRepo,
                             ClosedPeriodRepository closedPeriodRepo,
                             ServiceTools serviceTools) {
        this.settingRepo = settingRepo;
        this.closedPeriodRepo = closedPeriodRepo;
        this.serviceTools = serviceTools;
    }

    /**
     * Возвращает список всех закрытых периодов (от свежих к ранним).
     */
    public List<ClosedPeriod> getAllClosedPeriods() {
        return closedPeriodRepo.findAllByOrderByStartDateDescEndDateDesc();
    }

    /**
     * Добавляет новый закрытый период (интервал дат «с — по» включительно).
     */
    @Transactional
    public String addClosedPeriod(LocalDate startDate, LocalDate endDate, String comment) {
        if (startDate == null || endDate == null) {
            throw new IllegalArgumentException("Необходимо указать обе даты: начало и окончание периода!");
        }
        if (startDate.isAfter(endDate)) {
            throw new IllegalArgumentException("Дата начала периода не может быть позже даты окончания!");
        }
        if (closedPeriodRepo.existsOverlappingPeriod(startDate, endDate)) {
            throw new IllegalArgumentException("Указанный интервал пересекается с уже закрытым периодом!");
        }

        String cleanComment = (comment != null && !comment.trim().isEmpty()) ? comment.trim() : null;
        closedPeriodRepo.save(new ClosedPeriod(startDate, endDate, cleanComment));

        String periodStr = startDate.format(DATE_FMT) + " — " + endDate.format(DATE_FMT)
                + (cleanComment != null ? " (" + cleanComment + ")" : "");
        serviceTools.log("Закрытие периода: добавлен закрытый интервал " + periodStr);
        return "Период " + periodStr + " закрыт для редактирования.";
    }

    /**
     * Удаляет (открывает) выбранный закрытый период по его идентификатору.
     */
    @Transactional
    public boolean deleteClosedPeriod(Long id) {
        Optional<ClosedPeriod> periodOpt = closedPeriodRepo.findById(id);
        if (periodOpt.isPresent()) {
            ClosedPeriod p = periodOpt.get();
            closedPeriodRepo.delete(p);
            String periodStr = p.getStartDate().format(DATE_FMT) + " — " + p.getEndDate().format(DATE_FMT);
            serviceTools.log("Закрытие периода: открыт (удалён) период " + periodStr);
            return true;
        }
        return false;
    }

    /**
     * Возвращает true, если указанная дата попадает хотя бы в один закрытый период (включительно).
     */
    public boolean isDateLocked(LocalDate date) {
        return date != null && closedPeriodRepo.isDateInClosedPeriod(date);
    }

    /**
     * Находит закрытый период для указанной даты (для подсказок в интерфейсе).
     */
    public Optional<ClosedPeriod> findPeriodForDate(LocalDate date) {
        return (date != null) ? closedPeriodRepo.findFirstMatchingPeriod(date) : Optional.empty();
    }

    /**
     * Формирует понятное сообщение об отказе при попытке изменить закрытый период.
     */
    public String getLockedMessage(LocalDate date) {
        return findPeriodForDate(date)
                .map(p -> "Операция отклонена: дата " + date.format(DATE_FMT) + " входит в закрытый период ("
                        + p.getStartDate().format(DATE_FMT) + " — " + p.getEndDate().format(DATE_FMT) + ").")
                .orElse("Операция отклонена: выбранная дата относится к закрытому периоду.");
    }

    /**
     * Комплексная проверка даты перед сохранением операции: запрещает будущие даты и закрытые интервалы.
     */
    public void validateDateAllowed(LocalDate date) {
        if (date != null && date.isAfter(LocalDate.now())) {
            throw new IllegalArgumentException("Нельзя указывать дату в будущем!");
        }
        if (isDateLocked(date)) {
            throw new IllegalArgumentException(getLockedMessage(date));
        }
    }

    /**
     * Возвращает фактическую версию схемы БД, записанную в файле базы данных.
     */
    public int getActualDbVersion() {
        String dbVersionStr = settingRepo.findById("db.schema.version")
                .map(SystemSetting::getValue)
                .orElse("1");
        try {
            return Integer.parseInt(dbVersionStr.trim());
        } catch (NumberFormatException ignored) {
            return 1;
        }
    }

    /**
     * Проверяет совместимость структуры файла БД с текущей версией программы.
     */
    public boolean isDbCompatible() {
        return getActualDbVersion() == DataInitializer.EXPECTED_DB_VERSION;
    }
}

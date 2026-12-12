// 1. Объявление пакета: указывает, в какой папке проекта находится класс.
// Все сущности предметной области (модели БД) лежат в пакете model.
package ru.finsluzhenie.model;

// 2. Импорт аннотаций Jakarta Persistence API (JPA) — стандарта в Java
// для отображения обычных Java-классов на таблицы реляционной базы данных (ORM).
import jakarta.persistence.*;

/**
 * 3. Документирующий комментарий Javadoc: описывает назначение класса.
 * Отображается во всплывающих подсказках IntelliJ IDEA при наведении на Project в любом месте кода.
 */
// 4. @Entity говорит Spring Data JPA и Hibernate: «Этот класс — не просто объект в памяти,
// а сущность базы данных. Его экземпляры нужно сохранять и загружать из таблицы».
@Entity

// 5. @Table(name = "projects") задаёт точное имя таблицы в SQLite.
// Если не указать, Hibernate назвал бы таблицу "project" в единственном числе,
// а мы придерживаемся единого стиля множественного числа (transactions, app_users, projects).
@Table(name = "projects")
public class Project {

    // 6. @Id помечает поле, которое является первичным ключом (Primary Key) таблицы.
    // По этому полю база данных однозначно отличает одну запись от другой.
    @Id
    // 7. @GeneratedValue(strategy = GenerationType.IDENTITY) поручает самой базе данных (SQLite)
    // автоматически присваивать следующий порядковый номер (1, 2, 3...) при добавлении новой записи (AUTOINCREMENT).
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 8. @Column настраивает параметры столбца в таблице:
    // - name = "name" — имя колонки в БД;
    // - nullable = false — запрещает пустое значение (NOT NULL на уровне БД);
    // - unique = true — запрещает создавать два проекта с одинаковым названием (UNIQUE INDEX);
    // - length = 150 — ограничивает максимальную длину строки 150 символами.
    @Column(name = "name", nullable = false, unique = true, length = 150)
    private String name;

    // 9. Столбец для необязательного комментария.
    // Поскольку nullable не указан, по умолчанию разрешён NULL (комментарий можно не заполнять).
    @Column(name = "comment", length = 255)
    private String comment;

    // 10. Флаг активности проекта (по умолчанию true).
    // Нужен для «мягкого удаления» или скрытия старых проектов из выпадающего списка,
    // чтобы исторические траты прошлых лет не теряли привязку к проекту.
    @Column(name = "active", nullable = false)
    private boolean active = true;

    // 11. Пустой конструктор без параметров — обязательное требование спецификации JPA.
    // Hibernate использует его «под капотом», чтобы сначала создать пустой объект Project,
    // а затем заполнить его поля данными из строки таблицы SQLite.
    public Project() {}

    // 12. Удобный конструктор для нашего кода (например, при создании нового проекта в CategoryService),
    // чтобы сразу передать название и комментарий одной строкой: new Project(name, comment).
    public Project(String name, String comment) {
        this.name = name;
        this.comment = comment;
        this.active = true;
    }

    // 13. Стандартные геттеры и сеттеры (методы чтения и записи приватных полей).
    // Нужны шаблонизатору Thymeleaf (например, ${p.id}, ${p.name}) и Hibernate для доступа к полям.
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getComment() { return comment; }
    public void setComment(String comment) { this.comment = comment; }

    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}

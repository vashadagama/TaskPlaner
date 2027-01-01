package app;

import app.db.DatabaseConfig;
import app.db.DatabaseMigrator;
import app.db.JdbcTransaction;
import app.model.DependencyKind;
import app.model.Task;
import app.model.TaskStatus;
import app.model.TaskTag;
import app.model.TaskTree;
import app.repository.DependencyRepository;
import app.repository.EntryRepository;
import app.repository.ExitRepository;
import app.repository.JdbcExitRepository;
import app.repository.JdbcEntryRepository;
import app.repository.JdbcDependencyRepository;
import app.repository.JdbcLayoutRepository;
import app.repository.JdbcTaskRepository;
import app.repository.JdbcTreeRepository;
import app.repository.LayoutRepository;
import app.repository.TaskRepository;
import app.repository.TreeRepository;
import app.service.GraphService;
import app.service.TaskService;
import org.sqlite.SQLiteDataSource;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Создаёт (или пересоздаёт) демонстрационные деревья «Моя жизнь» в рабочей БД.
 *
 * <p>Скрипт идемпотентен: удаляет только дополнительные деревья, имя которых
 * начинается с «Моя жизнь», и создаёт их заново с актуальными относительными
 * сроками. Основное дерево «НАЧАЛО» и все остальные данные не затрагиваются.</p>
 */
public final class DemoLifeSeeder {

    private static final String DEMO_PREFIX = "Моя жизнь";

    private static final TaskTag WORK = new TaskTag("Работа", "#6D93D6");
    private static final TaskTag HOME = new TaskTag("Дом", "#D49A63");
    private static final TaskTag HEALTH = new TaskTag("Здоровье", "#61A97D");
    private static final TaskTag STUDY = new TaskTag("Учёба", "#B38BD4");
    private static final TaskTag LEISURE = new TaskTag("Отдых", "#62A7C2");

    private DemoLifeSeeder() {
    }

    public static void main(String[] args) {
        DatabaseConfig config = DatabaseConfig.fromEnv();
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl(config.jdbcUrl());
        new DatabaseMigrator(dataSource).migrate();

        TaskRepository taskRepository = new JdbcTaskRepository(dataSource);
        DependencyRepository dependencyRepository = new JdbcDependencyRepository(dataSource);
        LayoutRepository layoutRepository = new JdbcLayoutRepository(dataSource);
        TreeRepository treeRepository = new JdbcTreeRepository(dataSource);
        ExitRepository exitRepository = new JdbcExitRepository(dataSource);
        EntryRepository entryRepository = new JdbcEntryRepository(dataSource);
        TaskService taskService = new TaskService(
                taskRepository,
                dependencyRepository,
                layoutRepository,
                treeRepository,
                exitRepository,
                entryRepository,
                new JdbcTransaction(dataSource)
        );
        GraphService graphService = new GraphService(taskRepository, dependencyRepository);

        for (TaskTree tree : taskService.findAllTrees()) {
            if (!tree.main() && tree.name() != null && tree.name().startsWith(DEMO_PREFIX)) {
                taskService.deleteTree(tree.id());
                System.out.println("Удалено старое демо-дерево: " + tree.name());
            }
        }

        LocalDateTime now = LocalDateTime.now().withSecond(0).withNano(0);
        Seed seed = new Seed(taskService, now);
        TaskTree life = seed.seedLifeTree();
        TaskTree vacation = seed.seedVacationTree();
        TaskTree study = seed.seedStudyTree();

        // Разводим демо-деревья по горизонтали с запасом, чтобы при выборе любого
        // из них в экран помещалось только оно и соседние деревья не наезжали.
        TaskTree main = taskService.findMainTree().orElseThrow();
        long mainRoots = taskService.findTreeTasks(main.id()).stream()
                .filter(task -> task.getParentId() == null)
                .count();
        double baseX = 1200.0 + Math.max(0, mainRoots - 4) * 250.0;
        taskService.moveTree(life.id(), baseX, 0.0);
        taskService.moveTree(vacation.id(), baseX + 1300.0, 0.0);
        taskService.moveTree(study.id(), baseX + 2650.0, 0.0);

        System.out.println("Созданы демо-деревья:");
        for (TaskTree tree : List.of(life, vacation, study)) {
            List<Task> tasks = taskService.findTreeTasks(tree.id());
            long done = tasks.stream().filter(task -> task.getStatus() == TaskStatus.DONE).count();
            long inProgress = tasks.stream().filter(task -> task.getStatus() == TaskStatus.IN_PROGRESS).count();
            long cancelled = tasks.stream().filter(task -> task.getStatus() == TaskStatus.CANCELLED).count();
            System.out.printf("  «%s» (id=%d): задач %d, DONE %d, IN_PROGRESS %d, CANCELLED %d%n",
                    tree.name(), tree.id(), tasks.size(), done, inProgress, cancelled);
        }
        System.out.println("Зависимостей: " + taskService.findAllDependencies().size()
                + ", входных линий: " + taskService.findAllEntries().size()
                + ", готовых задач: " + graphService.getReadyTasks().size()
                + ", заблокированных: " + graphService.getBlockedTasks().size());
    }

    private static final class Seed {
        private final TaskService service;
        private final LocalDateTime now;

        private Seed(TaskService service, LocalDateTime now) {
            this.service = service;
            this.now = now;
        }

        private Task root(String name, String description, TaskTag tag, int priority,
                          LocalDateTime deadline, TaskTree tree) {
            return service.createTask(name, description, tag, priority, deadline, null, tree.id());
        }

        private Task child(String name, String description, TaskTag tag, int priority,
                           LocalDateTime deadline, Task parent) {
            return service.createTask(name, description, tag, priority, deadline, parent.getId());
        }

        private void dep(Task from, Task to, DependencyKind kind) {
            service.addDependency(from.getId(), to.getId(), kind);
        }

        private void required(Task from, Task to) {
            dep(from, to, DependencyKind.REQUIRED);
        }

        private void alternative(Task from, Task to) {
            dep(from, to, DependencyKind.ALTERNATIVE);
        }

        private void optional(Task from, Task to) {
            dep(from, to, DependencyKind.OPTIONAL);
        }

        private void status(Task task, TaskStatus status) {
            service.changeStatus(task.getId(), status);
        }

        private void entry(Task parent, Task child) {
            service.addEntry(parent.getId(), child.getId());
        }

        private TaskTree seedLifeTree() {
            TaskTree tree = service.createTree("Моя жизнь");

            // ---------------- Работа ----------------
            Task work = root("Работа",
                    "Ключевые рабочие задачи: отпуск, проект «Атлас», онбординг новичка и квартальный отчёт.",
                    WORK, 9, now.plusDays(10), tree);

            Task vacationApproval = child("Согласовать отпуск",
                    "Заявление в HR, передача задач коллеге и подтверждение дат.",
                    WORK, 6, now.plusDays(2), work);

            Task atlas = child("Запустить проект «Атлас»",
                    "Крупный проект: от требований и прототипа до демо и релиза. Внутри — вложенные подзадачи и AND/OR-сходимости.",
                    WORK, 10, now.plusDays(14), work);
            Task requirements = child("Собрать требования",
                    "Интервью с заказчиком и список требований.",
                    WORK, 8, now.minusDays(2), atlas);
            Task prototype = child("Подготовить прототип",
                    "Прототип интерфейса: макет, проверка сценариев и согласование.",
                    WORK, 9, now.plusDays(3), atlas);
            Task layout = child("Сверстать макет",
                    "Основные экраны и компоненты.",
                    WORK, 7, now.minusDays(1), prototype);
            Task scenarios = child("Проверить сценарии",
                    "Пройти основные пользовательские сценарии.",
                    WORK, 8, now.plusDays(1), prototype);
            Task prototypeApproval = child("Согласовать прототип",
                    "Финальное согласование прототипа с заказчиком.",
                    WORK, 8, now.plusDays(4), prototype);
            Task demo = child("Провести демо",
                    "Показать прототип заказчику.",
                    WORK, 9, now.plusDays(5), atlas);
            Task release = child("Финализировать релиз",
                    "Релиз готов, когда проведено демо, выбран хотя бы один вариант запуска и (по желанию) обновлена документация.",
                    WORK, 10, now.plusDays(7), atlas);
            Task variantA = child("Вариант A: рассылка",
                    "Альтернативный путь запуска — email-рассылка.",
                    WORK, 4, now.minusDays(3), atlas);
            Task variantB = child("Вариант B: публикация на сайте",
                    "Альтернативный путь запуска — публикация на сайте.",
                    WORK, 4, now.plusDays(5), atlas);
            Task docs = child("Обновить документацию",
                    "Необязательная задача: можно сделать после релиза.",
                    WORK, 3, now.plusDays(9), atlas);

            Task onboarding = child("Онбординг новичка",
                    "Полностью завершённая ветка: обе подзадачи выполнены, родитель стал DONE автоматически.",
                    WORK, 5, now.minusDays(4), work);
            Task access = child("Оформить доступы",
                    "Почта, репозиторий, таск-трекер.",
                    WORK, 5, now.minusDays(5), onboarding);
            Task intro = child("Провести вводную встречу",
                    "Знакомство с командой и процессами.",
                    WORK, 5, now.minusDays(4), onboarding);

            Task report = child("Сдать квартальный отчёт",
                    "Просроченная задача без предшественников — доступна к выполнению.",
                    WORK, 10, now.minusDays(1), work);

            // ---------------- Дом и быт ----------------
            Task home = root("Дом и быт",
                    "Домашние дела: коммуналка, продукты, ужин и быт.",
                    HOME, 7, now.plusDays(7), tree);

            Task utilities = child("Оплатить коммунальные услуги",
                    "Просроченный платёж — удобно проверить оранжевую подсветку и быструю отметку.",
                    HOME, 10, now.minusDays(1), home);

            Task groceries = child("Закупка продуктов",
                    "Цепочка «список → магазин → разобрать покупки» с необязательной доставкой.",
                    HOME, 8, now.plusDays(1), home);
            Task list = child("Составить список",
                    "Что купить на неделю.",
                    HOME, 6, now.minusDays(2), groceries);
            Task shop = child("Сходить в магазин",
                    "Закупка по списку.",
                    HOME, 8, now.plusHours(5), groceries);
            Task delivery = child("Заказать доставку продуктов",
                    "Необязательная альтернатива походу в магазин.",
                    HOME, 3, now.plusDays(1), groceries);
            Task unpack = child("Разобрать покупки",
                    "Разложить продукты по местам.",
                    HOME, 4, now.plusDays(1), groceries);

            Task cookPasta = child("Приготовить пасту",
                    "Альтернативный вариант ужина.",
                    HOME, 5, now.plusHours(4), home);
            Task orderPizza = child("Заказать пиццу",
                    "Альтернативный вариант ужина.",
                    HOME, 4, now.plusHours(4), home);
            Task dinner = child("Ужин",
                    "ИЛИ-сходимость: достаточно приготовить пасту или заказать пиццу.",
                    HOME, 7, now.plusHours(6), home);

            Task oldWardrobe = child("Разобрать шкаф",
                    "Отменённая задача для проверки статуса CANCELLED.",
                    HOME, 2, null, home);
            Task flowers = child("Полить цветы",
                    "Простая задача без предшественников — доступна к выполнению.",
                    HOME, 3, now.plusHours(3), home);

            // ---------------- Здоровье и развитие ----------------
            Task health = root("Здоровье и развитие",
                    "Привычки, английский, книга, врач и витамины.",
                    HEALTH, 8, now.plusDays(30), tree);

            Task morning = child("Утренняя рутина",
                    "Вложенная цепочка привычек: вода → зарядка → план дня.",
                    HEALTH, 6, null, health);
            Task water = child("Стакан воды",
                    "Первое дело утром.",
                    HEALTH, 3, null, morning);
            Task exercise = child("Зарядка 15 минут",
                    "Короткая разминка.",
                    HEALTH, 5, now.plusHours(3), morning);
            Task dayPlan = child("План дня",
                    "Записать три главные задачи дня.",
                    HEALTH, 6, now.plusHours(6), morning);

            Task english = child("Курс английского",
                    "Второй уровень уже выполнен, третий — следующий шаг.",
                    STUDY, 7, now.plusDays(14), health);
            Task lesson1 = child("Урок 1. Знакомство",
                    "Пройден.",
                    STUDY, 4, now.minusDays(10), english);
            Task lesson2 = child("Урок 2. Времена",
                    "Пройден.",
                    STUDY, 4, now.minusDays(6), english);
            Task lesson3 = child("Урок 3. Диалоги",
                    "Следующий урок курса.",
                    STUDY, 6, now.plusDays(2), english);

            Task doctor = child("Записаться к врачу",
                    "Плановая проверка.",
                    HEALTH, 9, now.plusDays(2), health);
            Task vitamins = child("Купить витамины",
                    "Необязательная связь от записи к врачу: покупка не блокируется.",
                    HEALTH, 4, now.plusHours(8), health);
            Task book = child("Прочитать книгу «Атомные привычки»",
                    "Читаю по главе в день.",
                    STUDY, 5, now.plusDays(10), health);
            Task running = child("Начать бегать по утрам",
                    "Отменённая привычка для проверки статуса CANCELLED.",
                    HEALTH, 2, null, health);

            // ---------------- Отдых и хобби ----------------
            Task leisure = root("Отдых и хобби",
                    "Поездка на выходные, завершение вложенной ветки и творчество.",
                    LEISURE, 5, now.plusDays(21), tree);

            Task weekend = child("Поездка на выходные",
                    "Пока подготовлены не все подзадачи — родитель не завершён, а стрелка к видео красная.",
                    LEISURE, 7, now.plusDays(5), leisure);
            Task route = child("Выбрать маршрут",
                    "Определиться с направлением.",
                    LEISURE, 4, now.minusDays(2), weekend);
            Task booking = child("Забронировать жильё",
                    "Забронировать домик или гостиницу.",
                    LEISURE, 6, now.plusDays(3), weekend);
            Task backpack = child("Собрать рюкзак",
                    "Собрать вещи после бронирования.",
                    LEISURE, 4, now.plusDays(4), weekend);

            Task video = child("Смонтировать видео о поездке",
                    "Заблокировано, пока не завершена вся вложенная ветка «Поездка на выходные».",
                    LEISURE, 3, now.plusDays(10), leisure);
            Task guitar = child("Научиться играть на гитаре",
                    "Простая задача без предшественников.",
                    LEISURE, 3, null, leisure);

            // ---------------- связи ----------------
            required(access, intro);
            required(requirements, demo);
            required(prototype, demo);
            required(layout, scenarios);
            required(scenarios, prototypeApproval);
            required(demo, release);
            alternative(variantA, release);
            alternative(variantB, release);
            optional(docs, release);
            required(list, shop);
            required(shop, unpack);
            optional(delivery, unpack);
            alternative(cookPasta, dinner);
            alternative(orderPizza, dinner);
            required(water, exercise);
            required(exercise, dayPlan);
            required(lesson1, lesson2);
            required(lesson2, lesson3);
            optional(doctor, vitamins);
            required(route, booking);
            required(booking, backpack);
            required(weekend, video);

            // Входные линии от заголовков родителей к их прямым подзадачам.
            // Они визуальные и не участвуют в блокировках.
            entry(work, vacationApproval);
            entry(work, atlas);
            entry(work, onboarding);
            entry(atlas, prototype);
            entry(atlas, demo);
            entry(prototype, scenarios);
            entry(prototype, prototypeApproval);
            entry(home, groceries);
            entry(home, dinner);
            entry(groceries, shop);
            entry(groceries, unpack);
            entry(health, morning);
            entry(health, english);
            entry(morning, exercise);
            entry(morning, dayPlan);
            entry(english, lesson3);
            entry(leisure, weekend);
            entry(leisure, video);
            entry(weekend, booking);

            // Явная стрелка выхода из подгруппы: когда вводная встреча выполнена,
            // линия подзадач «Онбординг новичка» завершается и родитель становится DONE.
            service.addExit(intro.getId());

            // ---------------- статусы: сначала листья, затем родители ----------------
            status(vacationApproval, TaskStatus.DONE);
            status(requirements, TaskStatus.DONE);
            status(layout, TaskStatus.DONE);
            status(variantA, TaskStatus.DONE);
            status(access, TaskStatus.DONE);
            status(intro, TaskStatus.DONE); // Онбординг новичка становится DONE автоматически.

            status(prototype, TaskStatus.IN_PROGRESS);
            status(atlas, TaskStatus.IN_PROGRESS);
            status(work, TaskStatus.IN_PROGRESS);

            status(list, TaskStatus.DONE);
            status(groceries, TaskStatus.IN_PROGRESS);
            status(oldWardrobe, TaskStatus.CANCELLED);
            status(home, TaskStatus.IN_PROGRESS);

            status(water, TaskStatus.DONE);
            status(morning, TaskStatus.IN_PROGRESS);
            status(lesson1, TaskStatus.DONE);
            status(lesson2, TaskStatus.DONE);
            status(english, TaskStatus.IN_PROGRESS);
            status(book, TaskStatus.IN_PROGRESS);
            status(running, TaskStatus.CANCELLED);
            status(health, TaskStatus.IN_PROGRESS);

            status(route, TaskStatus.DONE);
            status(weekend, TaskStatus.IN_PROGRESS);
            status(leisure, TaskStatus.IN_PROGRESS);

            return tree;
        }

        private TaskTree seedVacationTree() {
            TaskTree tree = service.createTree("Моя жизнь · Отпуск");
            TaskTag trip = new TaskTag("Отпуск", "#62A7C2");

            Task dates = root("Выбрать даты отпуска",
                    "Определить даты и сообщить команде.",
                    trip, 8, now.minusDays(5), tree);
            Task tickets = root("Купить билеты",
                    "Купить авиабилеты после выбора дат.",
                    trip, 9, now.plusDays(3), tree);
            Task hotel = root("Забронировать отель",
                    "Альтернативный вариант жилья.",
                    trip, 5, now.plusDays(5), tree);
            Task apartment = root("Снять апартаменты",
                    "Альтернативный вариант жилья.",
                    trip, 5, now.plusDays(5), tree);
            Task confirm = root("Подтвердить жильё",
                    "Нужны билеты и хотя бы один вариант жилья (ИЛИ).",
                    trip, 8, now.plusDays(7), tree);
            Task insurance = root("Оформить страховку",
                    "Необязательная задача — доступна сразу.",
                    trip, 4, now.plusDays(6), tree);
            Task suitcase = root("Собрать чемодан",
                    "Три подзадачи; родитель завершится автоматически, когда все они будут выполнены.",
                    trip, 6, now.plusDays(9), tree);
            Task documents = child("Документы", "Паспорт, билеты, брони.", trip, 7, now.plusDays(9), suitcase);
            Task clothes = child("Одежда", "По погоде и на все дни.", trip, 5, now.plusDays(9), suitcase);
            Task firstAid = child("Аптечка", "Лекарства и пластырь.", trip, 4, now.plusDays(9), suitcase);
            Task manager = root("Уведомить руководителя",
                    "После выбора дат отпуска.",
                    trip, 6, now.plusDays(4), tree);

            required(dates, tickets);
            required(dates, manager);
            required(tickets, confirm);
            alternative(hotel, confirm);
            alternative(apartment, confirm);
            optional(tickets, insurance);
            // Входные линии от заголовка «Собрать чемодан» к его подзадачам.
            entry(suitcase, documents);
            entry(suitcase, clothes);
            entry(suitcase, firstAid);

            // Подзадачи чемодана без зависимостей: можно отмечать в любом порядке.

            status(dates, TaskStatus.DONE);

            // документы/одежда/аптечка остаются TODO, чтобы можно было вручную проверить
            // авто-завершение родителя «Собрать чемодан».
            return tree;
        }

        private TaskTree seedStudyTree() {
            TaskTree tree = service.createTree("Моя жизнь · Учёба");

            Task java = root("Изучить Java",
                    "Глубокая вложенная ветка: 4 уровня задач.",
                    STUDY, 8, now.plusDays(30), tree);
            Task syntax = child("Синтаксис",
                    "Базовый синтаксис языка.",
                    STUDY, 6, now.plusDays(10), java);
            Task variables = child("Переменные и типы",
                    "Пройдено.",
                    STUDY, 4, now.minusDays(5), syntax);
            Task loops = child("Циклы и условия",
                    "Следующая тема после переменных.",
                    STUDY, 6, now.plusDays(3), syntax);
            Task oop = child("ООП",
                    "Объектно-ориентированное программирование.",
                    STUDY, 7, now.plusDays(20), java);
            Task classes = child("Классы и объекты",
                    "Основы ООП.",
                    STUDY, 5, now.plusDays(14), oop);
            Task inheritance = child("Наследование",
                    "После классов и объектов.",
                    STUDY, 5, now.plusDays(18), oop);
            Task practice = child("Практика",
                    "Небольшие упражнения.",
                    STUDY, 5, now.plusDays(25), java);
            Task exam = root("Сдать экзамен",
                    "Заблокирован, пока не завершена вся ветка «Изучить Java».",
                    STUDY, 9, now.plusDays(32), tree);
            Task portfolio = root("Собрать портфолио",
                    "Необязательная связь с изучением Java: доступно сразу.",
                    STUDY, 6, now.plusDays(28), tree);

            // Входные линии от заголовков к подзадачам вложенной ветки Java.
            entry(java, syntax);
            entry(java, oop);
            entry(java, practice);
            entry(syntax, variables);
            entry(syntax, loops);

            required(variables, loops);
            required(classes, inheritance);
            required(java, exam);
            optional(java, portfolio);

            status(variables, TaskStatus.DONE);
            status(syntax, TaskStatus.IN_PROGRESS);
            status(java, TaskStatus.IN_PROGRESS);
            return tree;
        }
    }
}

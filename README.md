# Funny → JVM

Компилятор учебного языка **Funny** в JVM-байткод и материалы курса [«Трансляция и верификация предметно-ориентированных языков»](https://github.com/nsu-fit/TVDSL). Репозиторий содержит домашние работы HW1–HW6, контрольные точки T0/T1 и финальную часть учебного проекта.

Компилятор написан на Java без внешних кодогенерационных зависимостей. Для массивов используется предоставленный курсом `ImmutableIntArray`.

## Быстрый старт

Требуется **JDK 26**: генератор использует стандартный Class-File API. Для запуска скриптов нужен PowerShell. Рантайм уже находится в `lib/funny-runtime.jar`.

Полная сборка и проверка:

```powershell
./verify-project.ps1
# Если JAVA_HOME/PATH указывают на другую версию JDK:
./verify-project.ps1 -Jdk 'C:/path/to/jdk-26'
```

Запуск демонстрационной Funny-программы одной командой:

```powershell
./run-funny.ps1 -Jdk 'C:/path/to/jdk-26' `
  examples/FinalDemo.funny FinalDemo demo '[5,1,9]'
# 16
```

Скрипт компилирует исходник, сохраняет `target/funny-run/FinalDemo.class` и вызывает функцию `demo` с массивом `[5,1,9]`.

Если JDK 26 уже выбран через `JAVA_HOME` или `PATH`, параметр `-Jdk` можно опустить.

## Команды компилятора

После `./verify-project.ps1` классы компилятора находятся в `target/project-check`:

```powershell
$cp = 'target/project-check;lib/funny-runtime.jar'

java -cp $cp org.example.FunnyCompiler tokens examples/FinalDemo.funny
java -cp $cp org.example.FunnyCompiler ast examples/FinalDemo.funny
java -cp $cp org.example.FunnyCompiler ir examples/FinalDemo.funny
java -cp $cp org.example.FunnyCompiler compile `
  examples/FinalDemo.funny FinalDemo target/demo
```

- `tokens` — токены с координатами;
- `ast` — типизированный AST в JSON;
- `ir` — оптимизированный TAC и CFG в DOT;
- `compile FILE CLASS OUTPUT_DIR` — генерация `OUTPUT_DIR/CLASS.class`.

Бонусные флаги для `compile` и `run` (перед именем файла):

- `--runtime-asserts` — вставляет в байт-код проверки `assert`/`assume`; нарушение бросает `AssertionError`;
- `--record-results` — множественный возврат выдаётся POJO-классом `CLASS$FUNCTION` вместо `int[]`.

```powershell
java -cp $cp org.example.FunnyCompiler run --runtime-asserts `
  examples/RuntimeChecks.funny RuntimeChecks target/bonus checked 3
# AssertionError: assert нарушен на 3:5  (код 2)

java -cp $cp org.example.FunnyCompiler run --record-results `
  examples/RecordResults.funny RecordResults target/bonus report 9 2
# [2, 9, [2, 9]]
```

### Компиляция и запуск

```text
FunnyCompiler run FILE.funny CLASS_NAME OUTPUT_DIR FUNCTION [ARG ...]
```

Целый аргумент задаётся числом, массив — как `[1,2,3]` или `[]`.

```powershell
java -Xverify:all -cp $cp org.example.FunnyCompiler run `
  examples/FinalDemo.funny FinalDemo target/demo demo '[5,1,9]'
# 16

java -Xverify:all -cp $cp org.example.FunnyCompiler run `
  examples/FinalDemo.funny FinalDemo target/demo minmax '[4,2,9]'
# [2, 9]

java -Xverify:all -cp $cp org.example.FunnyCompiler run `
  examples/FinalDemo.funny FinalDemo target/demo growarray
# [42, 0, 0, 17]
```

Команда `run` также сохраняет `.class` в указанный каталог. Коды завершения: `0` — успех, `1` — ошибка компиляции/CLI, `2` — исключение вызванной Funny-функции. При коде `2` исходное JVM-исключение печатается в `stderr`.

Для вызова сгенерированного класса из собственного Java-кода добавьте его каталог и `lib/funny-runtime.jar` в classpath. В Linux/macOS разделитель classpath — `:`, в Windows — `;`.

## Поддерживаемый язык

- целые `int` и массивы `int[]`;
- арифметика, сравнения, логические условия, унарный минус;
- присваивания, блоки, `if`/`else`, `while`;
- функции, прямые/вложенные/рекурсивные вызовы;
- множественный возврат целых через JVM `int[]` и кортежное присваивание;
- `length(a)`, чтение `a[i]`, функциональное обновление `a[i] = v`;
- пустая инициализация всех локальных и возвращаемых массивов;
- вывод типов локальных переменных;
- позиционные ошибки лексики, синтаксиса, имён, типов, сигнатур и read-only параметров;
- разбор и статическая типизация `requires`, `ensures`, `invariant`, формул, кванторов, `assert`/`assume`.

Один модуль порождает один `public final` класс. Каждая функция экспортируется как `public static` метод с исходным именем. Массивы представлены как `ImmutableIntArray`; обновление использует `with`, поэтому прежнее значение и исходный аргумент не изменяются.

### Границы текущей версии

- В множественном возврате поддерживаются только элементы `int`: обязательный ABI использует JVM `int[]`. Одиночный результат `int[]` поддерживается.
- JVM-бэкенд строится из типизированного AST. IR/CFG и оптимизации доступны отдельно через `ir`, но не применяются к итоговому классу.
- Контракты и инварианты проверяются синтаксически и по типам, но не доказываются. VC/SMT и translation validation не реализованы.
- Runtime `assert/assume` доступны только с флагом `--runtime-asserts` и не поддерживают кванторы и ссылки на формулы (диагностика с позицией).
- POJO-результаты (`--record-results`) — дополнительный режим; по умолчанию действует ABI `int[]`.

Реализованные бонусы описаны в [отчёте по бонусам](ReportBonus.md).
- Деление на ноль и ошибки индексов делегируются JVM и `ImmutableIntArray`.

Подробности ABI, copy-on-write, исключений и тестов — в [финальном отчёте](ReportFIN.md).

## Тестирование

`verify-project.ps1` запускает:

| Набор | Назначение |
|---|---|
| `ProjectRegression` | регрессии T0/T1: токены, AST, типы и JVM |
| `FinalRegression` | FIN: массивы, кортежи, рекурсия, CLI, диагностики и runtime-исключения |
| `HW6Regression` | 598 исполнительных проверок постусловий HW6 |
| `Main` | регрессии HW4: IR и эквивалентность до/после оптимизаций |
| CLI-проверки | запись `.class`, аргументы-массивы, результаты и код ошибки `2` |

Все JVM-проверки выполняются с `-Xverify:all`.

Отдельный запуск HW6:

```powershell
./hw6/verify.ps1 -Jdk 'C:/path/to/jdk-26'
# HW6 execution checks passed: 598 cases.
```

Отдельная модель HW5 на NuSMV описана в [`hw5/README.md`](hw5/README.md).

## Структура репозитория

```text
src/main/java/org/example/   лексер, парсер, типы, IR, JVM-бэкенд и CLI
src/test/java/org/example/   standalone regression-тесты
examples/                    примеры Funny и Java-вызова
hw5/                         модель и проверка temporal properties
hw6/                         четыре специфицированные функции и их проверка
lib/                         funny-runtime.jar и лицензия
run-funny.ps1                сборка, компиляция и запуск одной команды
verify-project.ps1           полный регрессионный прогон
ReportHW6.md                  wp, инварианты, варианты и доказательства
ReportFIN.md                  архитектура, ABI, рантайм и тестирование FIN
```

## Отчёты и спецификации

- [HW6 — логика Хоара и слабейшие предусловия](ReportHW6.md)
- [FIN — компилятор Funny в JVM-байткод](ReportFIN.md)
- [HW5 — проверка протокола «запрос — ответ»](hw5/README.md)
- [Спецификация Funny](https://github.com/nsu-fit/TVDSL/blob/main/funny.ru.md)
- [Требования учебного проекта](https://github.com/nsu-fit/TVDSL/blob/main/project/project_spec.md)

Библиотека `funny-runtime.jar` предоставлена курсом TVDSL и распространяется по лицензии [MIT](lib/TVDSL-LICENSE).

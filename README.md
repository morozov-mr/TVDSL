# TVDSL — компилятор Funny для JVM

Учебный проект по курсу TVDSL. В репозитории представлены контрольные точки T0 и T1, регрессии HW4 и отчёт HW5.

## Структура репозитория

| Файлы в корне | Назначение |
|---|---|
| `FunnyLexerGenerator.java`, `FunnyParser.java`, `Ast.java`, `TypeChecker.java` | Лексер, парсер, AST и проверка типов |
| `IR.java`, `IRGenerator.java`, `CFG.java`, `Optimizer.java` | Трёхадресный IR, граф потока управления и оптимизации |
| `Liveness.java`, `GraphColoring.java`, `IRInterpreter.java`, `Main.java` | Анализ живости, граф конфликтов, интерпретация IR и регрессии HW4 |
| `FunnyCompiler.java`, `JvmBackend.java` | CLI и генерация JVM-байткода через Class-File API |
| [ReportHW5.md](ReportHW5.md) | Свойства LTL/CTL, ручная проверка и контрпример NuSMV |

## Сборка и тесты

Требуется **JDK 26**. Выполните из корня репозитория:

```sh
javac -encoding UTF-8 -d out *.java
java -cp out org.example.Main
```

`Main` сверяет ожидаемые результаты и исключения до и после оптимизации. Регрессии проверяют в том числе распаковку кортежа и сохранение деления на ноль после DCE. Ошибка проверки завершает процесс с ненулевым кодом.

## T0 и T1

| Команда | Результат |
|---|---|
| `java -cp out org.example.FunnyCompiler tokens FILE.funny` | Токены с координатами |
| `java -cp out org.example.FunnyCompiler ast FILE.funny` | Типизированное AST в JSON |
| `java -cp out org.example.FunnyCompiler ir FILE.funny` | Оптимизированный IR и CFG в формате DOT |
| `java -cp out org.example.FunnyCompiler compile FILE.funny CLASS_NAME out` | JVM-класс `out/CLASS_NAME.class` |

В AST обновление `a[i] = v` представлено как присваивание `a` результата `ArrayUpdate(a, i, v)`. Проверка типов выводит типы локальных переменных, запрещает запись в параметры и проверяет сигнатуры вызовов и арность кортежей.

Бэкенд генерирует один открытый финальный класс на модуль и открытый статический метод на функцию. Целые отображаются в JVM `int`, кортежи целых — в `int[]` в порядке `returns`. Один результат-массив отображается в `ImmutableIntArray`. Для запуска сгенерированных методов, работающих с массивами, добавьте [официальный funny-runtime.jar](https://github.com/nsu-fit/TVDSL/blob/main/project/runtime/funny-runtime.jar) в classpath. Кортежи с массивами в прототипе отклоняются с диагностикой. Предикаты и контракты проверяются статически, а проверки аннотаций времени выполнения в байткод не добавляются.

### Пример запуска на JVM

Сохраните как `Demo.funny`:

```text
pair() returns a:int, b:int { a = 1; b = 2; }

value() returns r:int uses x, y {
    x, y = pair();
    r = x + y;
}
```

Сохраните как `RunDemo.java`:

```java
class RunDemo {
    public static void main(String[] args) {
        System.out.println(Demo.value());
    }
}
```

```sh
java -cp out org.example.FunnyCompiler compile Demo.funny Demo out
java -Xverify:all -cp out RunDemo.java
```

Ожидаемый вывод — `3`.

### Настройки оптимизатора

Все четыре флага по умолчанию включены.

| Флаг | Проход |
|---|---|
| `constantPropagation` | Локальное распространение и свёртка констант |
| `algebraicSimplify` | Алгебраические упрощения с использованием известных констант |
| `deadCodeElimination` | Удаление неиспользуемых временных инструкций |
| `cse` | Локальное устранение общих подвыражений |

```java
Optimizer optimizer = new Optimizer();
optimizer.constantPropagation = true;
optimizer.algebraicSimplify = true;
optimizer.deadCodeElimination = true;
optimizer.cse = false;
optimizer.optimize(program, CFG.build(program));
```

DCE сохраняет потенциально аварийные операции. Например, после упрощения `(1 / z) * 0` само деление всё ещё выполняется и при `z = 0` выбрасывает `ArithmeticException`.

## HW5 — протокол «запрос — ответ»

[Отчёт HW5](ReportHW5.md) содержит результаты пяти проверок и разбор бесконечной трассы без ответа. Для воспроизведения сохраните следующую модель как `request-reply.smv` и запустите её в [NuSMV](https://nusmv.fbk.eu/downloads.html).

```smv
MODULE main
FROZENVAR
  allow_wait : boolean;
VAR
  phase : {idle, request, ack, error};
ASSIGN
  init(phase) := idle;
  next(phase) := case
    phase = idle                 : request;
    phase = request & allow_wait : {request, ack};
    phase = request              : ack;
    phase = ack                  : idle;
    TRUE                         : error;
  esac;

INIT allow_wait = TRUE;
LTLSPEC NAME no_error := G (phase != error);
LTLSPEC NAME starts_with_request := G ((phase = idle) -> X (phase = request));
LTLSPEC NAME ack_resets := G ((phase = ack) -> X (phase = idle));
LTLSPEC NAME eventual_ack := G ((phase = request) -> F (phase = ack));
CTLSPEC NAME ack_possible := AG ((phase = request) -> EF (phase = ack));
```

```sh
NuSMV request-reply.smv
```

При `INIT allow_wait = TRUE` NuSMV находит контрпример к `eventual_ack`. Замените `TRUE` на `FALSE` в строке `INIT` и повторите запуск. В исправленной модели выполняются все пять свойств.

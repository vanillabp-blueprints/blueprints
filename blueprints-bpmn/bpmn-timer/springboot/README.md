![Header](./readme/vanillabp-headline.png)

# Timers

[![Apache License V.2](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](./LICENSE)

Waiting is part of most business processes: a cool-off period before something is sent, a
deadline after which a request is chased or dropped. A BPMS (business process management
system) does that waiting for you. This blueprint shows two kinds of it: one delays the
process, the other takes work away. And it shows what the application has to do when the
business case changes while the workflow waits.

1. [What this blueprint shows](#what-this-blueprint-shows)<br>
   The aspect this blueprint explains, and why it is done this way.
2. [Delta to the base blueprint](#delta-to-the-base-blueprint)<br>
   What differs from the base blueprint, file by file.
3. [Running it](#running-it)<br>
   How to build it, start it and walk through it.
4. [How it works](#how-it-works)<br>
   The files which matter, in the order they are used.
5. [Documentation](#documentation)<br>
   Where the reference documentation answers the rest.
6. [Noteworthy & Contributors](#noteworthy--contributors)<br>
   Who develops VanillaBP.
7. [License](#license)<br>
   The terms under which you may use this code.

## What this blueprint shows

![The loan approval process, with a timer in the sequence flow and a deadline on a task](docs/loan_approval.png)

The loan approval of the base blueprint, with a partner who has to approve the loan, and two
timers around that:

- **A timer in the sequence flow.** After the rating the workflow just waits. Only then is the
  partner asked. Nothing of the application runs in the meantime: no thread, no scheduler, no
  `sleep`. The BPMS holds the instance and wakes it up. How long it waits is worked out by a
  getter of the workflow aggregate.
- **A deadline on the waiting task.** The task which asks the partner carries an interrupting
  timer boundary event. If no answer arrives in time, the workflow leaves the task and takes
  the path behind the timer. There the process decides what a missed deadline means. The
  deadline ends at a time of day in the time zone of the business, whatever zone the machine
  runs in.
- **A change while the workflow waits.** The customer may withdraw during the cool-off
  period. A gateway behind the timer reads `withdrawn` and ends the workflow instead of asking
  the partner.

With the second one the application notices something. An interrupting boundary event cancels
the open task. The handler is called once more with `@TaskEvent CANCELED`, so it can drop the
task id it kept. **Not every BPMS reports that**, so an application must not rely on it.
Answering a task that is gone does nothing either way.
[The adapter's wiki page](https://github.com/vanillabp/adapter-platform-integration/wiki/BPMS-adapters)
says which engines deliver cancellations. The test of this blueprint asserts the cleared id
only where it is delivered.

The two timers get their durations in two different ways, and that is a decision, not a
detail. The cool-off period follows a rule: a large loan, 10000 or more, gives the customer
twice as long to withdraw. That rule is Java, a getter of the aggregate:

```java
@SyncWithBPMS
public String getCoolOffPeriod() {

  return amount >= LARGE_LOAN ? COOL_OFF_PERIOD_OF_A_LARGE_LOAN : COOL_OFF_PERIOD;

}
```

The timer reads only the name: `${coolOffPeriod}` on Camunda 7, `=coolOffPeriod` on Camunda 8.
So the rule can change, for example to count business days, and the model stays the same. A
literal such as `PT10S` would work too, for a period which never depends on the business case.
But changing a literal means a new process version, with instances still running on the old
one.

The BPMS does not call the getter. VanillaBP calls it whenever it talks to the BPMS for the
workflow, and the BPMS keeps the result. The timer reads the result of the last such moment.
Here that is the end of the credit rating, the task right before the timer. A value worked out
from the amount is still right then. A value counted from the current time is as old as that
moment, so count from a point in time the aggregate stores.

The deadline belongs to the business. The partner has three days to answer, and then the rest
of that day until the office closes at 17:00 in Vienna. So it is configuration of the module,
in `loan-approval.yaml`:

```yaml
loan-approval:
  partner-deadline: P3D
  office-closes-at: "17:00"
  zone: Europe/Vienna
```

When the loan is requested, `PartnerDeadline` works out the end of the deadline and the
aggregate keeps it, for example `2026-11-28T17:00:00+01:00`. The timer boundary event reads it
with an expression: `${partnerDeadline}` on Camunda 7, `=partnerDeadline` on Camunda 8. The
value a workflow started with stays its deadline, even if the configuration changes later.

An expression reads the aggregate, so the attribute it names has to travel to the BPMS. The
class carries `@NoSyncWithBPMS`. The getter `getCoolOffPeriod` and the attribute
`partnerDeadline` carry `@SyncWithBPMS`, and so does `withdrawn`, see below. So the engine
holds the aggregate's ID and these three values. The cool-off period is a `String`, because a
`Duration` of ten seconds would reach the model as `PT10S` anyway, and one of three days as
`PT72H`. The deadline is a `String` as well, so the model reads it with its offset. The wiki page
[Timers](https://github.com/vanillabp/adapter-platform-integration/wiki/Timers#a-deadline-out-of-the-workflow-aggregate)
explains the expression and which Java types fit.

The withdrawal needs one more call. VanillaBP writes the shared values of the aggregate when
it talks to the BPMS anyway: at the start, when a task is done, when a message is correlated.
While the timer waits, none of this happens. So the customer withdraws, the application sets
`withdrawn`, and the BPMS still holds `false`. The gateway would read `false` and ask the
partner. `Workflow` therefore tells the BPMS that the aggregate changed:

```java
public void loanWithdrawn(final Aggregate loanApproval) {
  bpms.aggregateChanged(loanApproval);
}
```

The call does not say WHAT is written. That is still decided by `@SyncWithBPMS`, here on
`withdrawn`. It only says "read the aggregate again". It is sent after the transaction has
committed, like every other operation on the BPMS, and it reads the values when it is sent.
This works the same on every BPMS. A gateway reads process variables on all of them, and the
call writes them. The wiki page
[The workflow aggregate](https://github.com/vanillabp/spi-for-java/wiki/The-workflow-aggregate#tell-the-bpms-that-the-aggregate-changed)
explains the second form, `aggregateChanged(aggregate, taskId)`, which writes into the scope a
task runs in.

### A time of day in the time zone of the business

"17:00" means nothing until somebody says where. The BPMS does not know the time zone of the
business, so it cannot read a time in it. A BPMS which runs inside the application reads a date
without an offset, such as `2026-11-28T17:00:00`, in the time zone of the machine. Another BPMS
refuses such a date: when the model is deployed, if the date is written into it, and with an
incident, if an expression returns it. A cron expression in a timer cycle, such as
`0 0 6 1 * ?`, runs in the time zone of the machine the engine runs on. For a remote engine that
is the machine of its cluster, which often runs on UTC.

So the module works out the time itself, in Java, where the zone is configuration:

```java
.partnerDeadline(PartnerDeadline.endsAt(
    ZonedDateTime.now(properties.getZone()),
    properties.getPartnerDeadline(),
    properties.getOfficeClosesAt()))
```

The result carries its offset: `+01:00` in winter, `+02:00` in summer. A date with an offset
names one moment, and every BPMS fires the timer at that moment. Java knows when summer time
starts, so the model needs no rule for it.

Do not set the time zone of the machine instead, for example with `-Duser.timezone`. It moves
every time of every other module of the application, and every time in the log. And the next
machine it runs on does not have the setting.

A timer start event is harder. No workflow aggregate exists before it fires, so there is no
value to read. Its cycle is a literal of the model, and a cron in it runs in the zone the BPMS
chooses. A cycle written as a duration, such as `R/PT1H`, does not depend on a zone. A
schedule like "the first of every month at 06:00 in Vienna" cannot be written into the model
today so that it holds on every BPMS. One way out is a workflow which waits for a date with
an offset, as the deadline here does, and starts the next round when it fires.

## Delta to the base blueprint

Compared to [`module-single`](https://github.com/vanillabp-blueprints/module-single-springboot):

|                        File                         |                                                                                          What is different                                                                                          |
|-----------------------------------------------------|-----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `loan_approval.bpmn`                                | a timer catch event which reads `coolOffPeriod`, a gateway behind it which reads `withdrawn`, a task waiting for a partner, and a timer boundary event on it which reads the date `partnerDeadline` |
| `WorkflowTaskHandler.java`                          | the `@WorkflowTask` method of the waiting task, taking `@TaskId` and `@TaskEvent`, and `confirmWithdrawal`                                                                                          |
| `Workflow.java`                                     | `completeTask` and `aggregateChanged` in addition to `startWorkflow`                                                                                                                                |
| `Service.java`                                      | works out the deadline, takes a withdrawal, sends the request, keeps the task id, answers it, and notes a missed deadline                                                                           |
| `PartnerDeadline.java`                              | new: the end of the deadline, worked out in the time zone of the business and written with its offset                                                                                               |
| `PartnerApprovalClient.java`                        | new: the port to the partner, so a test can replace it                                                                                                                                              |
| `LocalPartnerApprovalClient.java`                   | new: a stand-in partner, so the blueprint runs without one                                                                                                                                          |
| `ApiController.java`                                | the withdrawal, and the callback carrying the partner's answer and the task id                                                                                                                      |
| `loan-approval/openapi/loan-approval.yaml`          | the URLs `withdraw` and `partner-approved/{taskId}`                                                                                                                                                 |
| `Aggregate.java`                                    | `partnerApprovalTaskId`, `partnerApproved`, `timedOut`, `withdrawalConfirmed`, and `partnerDeadline`, `withdrawn` and the getter `getCoolOffPeriod`, which the BPMS reads                           |
| `loan-approval.yaml`, `LoanApprovalProperties.java` | `partner-deadline: P3D`, `office-closes-at: "17:00"` and `zone: Europe/Vienna`, the business values of the deadline                                                                                 |
| `application.yaml`                                  | `partner-deadline: PT60S` and no closing time in the test and in the demo application, so nobody waits three days                                                                                   |
| `LoanApprovalIT.java`                               | one test per outcome: answered in time, not answered at all, and withdrawn during the cool-off period, and one for the cool-off period of a large loan                                              |
| `PartnerDeadlineTest.java`                          | new: the deadline in winter and in summer, and after the office closed                                                                                                                              |
| `PartnerApprovalSimulator.java`, `Simulator.java`   | new in the tests: the simulator which stands in for the partner, and its base class from the test harness                                                                                           |
| `pom.xml`, `loan-approval/pom.xml`                  | hands the BPMS of the build to the tests, for the assertion about cancellations                                                                                                                     |

## Running it

Requires a JDK 21 or newer. Camunda 7 is embedded, so nothing else has to run:

```bash
mvn install verify
```

To run it on another BPMS, pick another Maven profile. Not one line of Java changes:

```bash
mvn install verify -Pcamunda8
```

Camunda 8 is a remote engine, so a cluster has to run. Start one. Its address and everything
else specific to that engine are in its profile file
`application/src/main/resources/application-camunda8.yaml`. The module's own test has a copy:

```yaml
vanillabp:
  adapters:
    camunda8:
      # Camunda 8 is a remote engine: point this at your cluster.
      rest-address: http://localhost:8080
      # With a lease, the cluster takes the answer of the current activation only. The key
      # has no default. The 8.8 and 8.9 lines accept it and do nothing. On an 8.10 cluster
      # older than 8.10.10, a leased job can wait a whole job-timeout for nobody, and the
      # adapter warns at startup. Choose 'do-not-use' there. The cluster never takes a
      # lease off a job again. The wiki says why:
      # https://github.com/vanillabp/camunda8-adapter/wiki/Configuration#a-job-somebody-else-holds
      job-lease: use
```

The blueprint leases its jobs. With a lease, the cluster takes the answer of the current
activation only, so a run whose lock ran out cannot overwrite what a newer run wrote. On an 8.10
cluster older than 8.10.10, a leased job can wait a whole `job-timeout` for nobody. The adapter
then warns at startup, so choose `do-not-use` there. The cluster never takes a lease off a job
again. The
[wiki of the Camunda 8 adapter](https://github.com/vanillabp/camunda8-adapter/wiki/Configuration#a-job-somebody-else-holds) explains why.

The file is loaded because the Maven profile `camunda8` sets the Spring profile of the same
name. So you choose the engine once, on the Maven command line. The build, the tests and
`spring-boot:run` all follow it.

[Operaton](https://operaton.org), the open source successor of Camunda 7, is embedded as well
and needs nothing else either. The BPMN files are the ones of Camunda 7, because Operaton reads
their `camunda:` attributes:

```bash
mvn install verify -Poperaton
```

[CIB seven](https://cibseven.org), a fork of Camunda 7 made by CIB software, is embedded as
well and needs nothing else either. The BPMN files are the ones of Camunda 7, because CIB seven
reads their `camunda:` attributes:

```bash
mvn install verify -Pcibseven
```

Start the application:

```bash
mvn -pl application spring-boot:run
```

You see nothing about identifiers at startup. The BPMS profiles of this blueprint set
`name-clash-avoidance: use-prefix`. So VanillaBP puts the workflow module ID in front of every
identifier before it reaches the engine, and takes it off again on the way back. The BPMN
files, the business code and the rest of the configuration keep the plain names. No tenant is
involved, which matters on a BPMS licensed per tenant.
[The wiki](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-modules#how-name-clashes-are-avoided)
explains the modes and what each of them costs.

Start a loan approval. This is the only URL you need:

```
http://localhost:8080/loan-approval/api/start?amount=5000
```

The rating is done at once. The partner is asked ten seconds later, twenty for a loan of 10000
or more. The deadline counts from the request. The module gives the partner three days and the
rest of the day, but the demo application shortens that to one minute in its
`application.yaml`:

```
Loan approval '0f7c…' started. The customer may withdraw during the cool-off period:
  Withdraw -> http://localhost:8080/loan-approval/api/0f7c…/withdraw
Credit rating of loan approval '0f7c…' is 50
Partner was asked to approve loan approval '0f7c…' (5000 at a rating of 50)
Loan approval '0f7c…' waits for the partner, but not forever - the task carries a deadline at 2026-11-25T10:15:42+01:00:
  Approved -> http://localhost:8080/loan-approval/api/0f7c…/partner-approved/1a2b…
```

Open that URL quickly, and the answer is accepted:

```
The partner approved loan approval '0f7c…'
The customer of loan approval '0f7c…' was informed
```

Wait instead, and the deadline ends the wait by itself:

```
The partner request of loan approval '4b21…' was canceled
Nobody answered for loan approval '4b21…' in time
```

Or open the withdraw URL within the ten seconds of the cool-off period. Then the partner is
never asked:

```
The customer withdrew loan approval '0f7c…'
The withdrawal of loan approval '0f7c…' was confirmed
```

The first of the two lines about the deadline is the cancellation. It reaches the same handler that sent the
request, on a BPMS that reports cancellations. If you open the URL afterwards, the answer is
that this request is not open any more. The application decides that on its own.

Camunda 7 serves its own web applications, and the `camunda7` profile of this blueprint
configures a user for them. They are the quickest way to see a timer: the instance sits at the
catch event with the time it will fire. Where they are served and how to log in is in the
[adapter's wiki](https://github.com/vanillabp/camunda7-adapter/wiki/Cockpit-Tasklist-and-Admin).

## How it works

|                                          File                                          |                                                         Role                                                         |
|----------------------------------------------------------------------------------------|----------------------------------------------------------------------------------------------------------------------|
| `loan-approval/src/main/resources/loan-approval/processes/camunda7/loan_approval.bpmn` | the process: a timer catch event, a gateway behind it, a waiting task and an interrupting timer boundary event on it |
| `.../loanapproval/WorkflowTaskHandler.java`                                            | the method of the waiting task: `@TaskId` to keep, `@TaskEvent` to hear about the cancellation                       |
| `.../loanapproval/Service.java`                                                        | takes a withdrawal, asks the partner once, answers the task, and notes a missed deadline                             |
| `.../loanapproval/Workflow.java`                                                       | `aggregateChanged` and `completeTask`, the only place `ProcessService` is used                                       |
| `.../loanapproval/model/Aggregate.java`                                                | the task id, the answer, whether the deadline ran out, and the three values the model reads, one of them a getter    |
| `.../loanapproval/PartnerDeadline.java`                                                | the end of the deadline, in the time zone of the business, with its offset                                           |
| `loan-approval/src/main/resources/loan-approval/loan-approval.yaml`                    | the deadline as the business wants it: three days, until the office closes at 17:00 in Vienna                        |
| `loan-approval/src/test/resources/application.yaml`                                    | the same keys: one minute, no closing time and a far away time zone, so the test is fast and proves the offset       |
| `loan-approval/src/test/.../LoanApprovalIT.java`                                       | answered in time, not answered at all, withdrawn while the workflow waits, and the cool-off period of a large loan   |

Neither timer costs the application anything while it runs. The BPMS stores the due date, wakes
the instance up and delivers the next task. That is the reason to model waiting instead of
building it. A restart, a deployment or a night without traffic changes nothing about a due
date.

The tests wait for the aggregate, not for a clock. A timer fires when the BPMS gets to it. So a
test that sleeps for exactly three seconds fails on a slow machine.

The test of the withdrawal waits until the rating is stored. From then on the workflow waits
for its timer, and the BPMS holds `withdrawn` as `false`. The test withdraws and expects the
withdrawn branch. Take `aggregateChanged` out of `Workflow`, and the gateway asks the partner
instead. The test fails then, which is the point of it.

The test of the large loan measures the time from the request to the question to the partner.
A timer never fires before it is due, on any BPMS. So the partner cannot be asked before the
twenty seconds the getter works out for a large loan. If the timer read `PT10S` instead, the
partner would be asked after ten seconds, and the test fails. That is the reason for the test.
Only this one test waits twenty seconds. The others request a small loan.

A deadline of three days cannot be tested by waiting for it. Because it comes from
configuration, the test does not need to. Its own `application.yaml` sets
`loan-approval.partner-deadline: PT60S` and no closing time, and that wins over the file of the
module. The model, the code and the expression stay exactly what the application runs. Only the
deadline the aggregate keeps is earlier. A deadline as a literal in the model cannot be
shortened like this. You would need a second model for the test, and then the test does not
prove the model you deploy.

The same file sets the zone `Pacific/Kiritimati`, fourteen hours ahead of UTC. No build
machine runs in it. So if the deadline lost its offset, a BPMS which reads it in the zone of
the machine would fire the timer many hours late, and a BPMS which refuses it would never fire
it. Either way the test of the deadline would time out. The test
also checks that the deadline ends with `+14:00`. `PartnerDeadlineTest` checks the rule
itself without a BPMS: 17:00 in Vienna is `+01:00` in November and `+02:00` in July, and a
period which runs out after the office closed ends the next day.

## Documentation

- [Workflow tasks](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-tasks#parameters): `@TaskId` and `@TaskEvent`, the two parameters this blueprint needs
- [Completing and canceling asynchronous tasks](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-tasks#completing-and-canceling-asynchronous-tasks): the rules the answer follows, and what happens to a task that is gone
- [BPMS adapters](https://github.com/vanillabp/adapter-platform-integration/wiki/BPMS-adapters): which engine reports a cancellation to the application, and which does not
- [Tell the BPMS that the aggregate changed](https://github.com/vanillabp/spi-for-java/wiki/The-workflow-aggregate#tell-the-bpms-that-the-aggregate-changed): `aggregateChanged`, and the form which writes into the scope of a task
- [Telling the BPMS that the aggregate changed](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-aggregates#telling-the-bpms-that-the-aggregate-changed): when the values are written, and what each BPMS does with them
- [Timers](https://github.com/vanillabp/adapter-platform-integration/wiki/Timers#a-deadline-out-of-the-workflow-aggregate): a deadline read from the workflow aggregate, and which Java types fit
- the wiki of the BPMS adapter you use: in which time zone that BPMS reads a time without an offset, and a cron expression
- [Wiring an expression](https://github.com/vanillabp/spi-for-java/wiki/Wiring-an-expression): how an expression in the model reads a getter of the aggregate
- [What is shared, and when](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-aggregates#what-is-shared-and-when): when VanillaBP calls a getter, and why its value is the one of the last sync point
- the wiki of the BPMS adapter you use: how timers are executed, and what an expression instead of a literal duration may read

This blueprint is developed in the monorepo
[`blueprints`](https://github.com/vanillabp-blueprints/blueprints). This repository is a
read-only mirror, **issues and pull requests belong there.**

## Noteworthy & Contributors

[VanillaBP](https://www.github.com/vanillabp/spi-for-java) was developed by [Phactum](https://www.phactum.at) with the
intention of giving back to the community as it has benefited the community in the past.

![Phactum](./readme/phactum.png)

## License

Copyright 2026 Phactum Softwareentwicklung GmbH

Licensed under the Apache License, Version 2.0

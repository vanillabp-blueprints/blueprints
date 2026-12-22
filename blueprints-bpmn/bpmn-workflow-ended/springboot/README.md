![Header](./readme/vanillabp-headline.png)

# Learning that a workflow ended

[![Apache License V.2](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](./LICENSE)

An application usually wants to know when a business case is closed. The usual way to find out
is a service task in front of the end event, then a second one in front of the next end event,
and so on. This blueprint shows the other way: one method, called at whichever end the workflow
reaches.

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

![The loan approval process, with two ends](docs/loan_approval.png)

The loan approval ends in two places. One end has a task in front of it, because telling the
customer is work somebody has to do. The other has nothing in front of it. The application
learns about that end just as well:

```java
@WorkflowEnded
public void loanApprovalEnded(final Aggregate loanRequest, final WorkflowEnd end) {
  loanApproval.closed(loanRequest, end);
}
```

The method sits in the same class as the `@WorkflowTask` methods, because it is the same
direction: the BPMS (business process management system) calls in. VanillaBP loads the
aggregate, calls the method and saves the aggregate, exactly as for a task. It may take the
aggregate, the `WorkflowEnd`, or both in either order.

**When to use which.** A task in front of an end event is for WORK: sending a letter, charging
a card, calling a system next door. It belongs in the model because it belongs to the process,
and it has to be visible there. `@WorkflowEnded` is for the FACT that the case is closed:
writing a closing time, releasing a reservation, letting a list of open cases shrink. A task
for that adds a box to the diagram for something the engine already knows. You would also have
to repeat it in front of every end event you add later.

**What the record tells you.** `WorkflowEnd` carries how the workflow ended, when, and which
end event it reached:

|         Value         |                                                    What it means                                                    |
|-----------------------|---------------------------------------------------------------------------------------------------------------------|
| `kind() == COMPLETED` | the workflow reached an end event                                                                                   |
| `kind() == CANCELED`  | it ended without reaching one. The BPMS decides which modelled paths lead there, and its adapter says which ones do |
| `time()`              | when it ended, as the BPMS reports it, or when VanillaBP was told, where the BPMS does not report it                |
| `endEventId()`        | the BPMN id of the end event, or `null` where the BPMS does not report it                                           |

**Not every BPMS reports the same.** Camunda 7 names the end event. Camunda 8 does not, so
`endEventId()` is `null` there, and this blueprint's test does not assert it. Whether a
cancelled workflow is reported at all differs too. The adapter of each engine says what its own
does, for
[Camunda 8](https://github.com/vanillabp/camunda8-adapter/wiki/Deviations#a-cancelled-workflow-reports-no-end-before-line-810).
Write code which works in every case. A `null` end event is normal. A business decision must
not rely on a difference which a BPMS may not make. What a model looks like decides nothing
here. A terminate end event and an interrupting event subprocess look like a cancelation, but
both Camunda engines report them as `COMPLETED`.

**The notification arrives at least once.** After a crash it may arrive twice, so the method
has to cope with that. Writing a closing time and a status copes with it. Sending a letter does
not, and that is what a task in front of the end event is for.

## Delta to the base blueprint

Compared to [`module-single`](https://github.com/vanillabp-blueprints/module-single-springboot):

|                        File                         |                                   What is different                                   |
|-----------------------------------------------------|---------------------------------------------------------------------------------------|
| `loan_approval.bpmn`                                | two end events, one with a task in front of it and one without                        |
| `WorkflowTaskHandler.java`                          | the `@WorkflowEnded` method next to the `@WorkflowTask` methods                       |
| `Service.java`                                      | closes the business case, and does the work of the task in front of the other end     |
| `Aggregate.java`                                    | when the case was closed, how, and at which end event                                 |
| `loan-approval.yaml`, `LoanApprovalProperties.java` | the threshold the gateway routes on                                                   |
| `LoanApprovalIT.java`                               | one test per end. The interesting one is the end with nothing modelled in front of it |

The gateway is not the subject here. It exists so that the process has two ends.
[`bpmn-gateways`](https://github.com/vanillabp-blueprints/bpmn-gateways-springboot) explains
decisions.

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

The amount decides which end the workflow reaches. So this is the URL to play with:

```
http://localhost:8080/loan-approval/api/start?amount=5000
```

An amount of 5000 gives a rating of 50, above the configured minimum of 30. So the customer is
informed, and the workflow ends there:

```
Credit rating of loan approval '1e2f…' is 50, which counts as 'acceptable'
The customer of loan approval '1e2f…' was informed
Loan approval '1e2f…' is closed (COMPLETED at 2026-08-15T13:52:01.774Z, end event 'EndEvent_LoanApproved')
```

An amount of 300 takes the other branch, where nothing is modelled at all. The application is
told anyway:

```
Credit rating of loan approval 'e0f5…' is 3, which counts as 'too-low'
Loan approval 'e0f5…' is closed (COMPLETED at 2026-08-15T13:52:02.154Z, end event 'EndEvent_LoanRejected')
```

On Camunda 8 the same two runs report `end event 'null'`, because that engine does not name the
end event. Everything else is the same, and no Java differs.

The result of a run is at

```
http://localhost:8080/loan-approval/api/{loanRequestId}
```

Camunda 7 serves its own web applications, and the `camunda7` profile of this blueprint
configures a user for them. They are where an ended instance disappears from the running ones,
and that is the view this blueprint replaces for your application: your users should not have
to look into a BPMS to see whether a case is closed. Where they are served and how to log in is
in the
[adapter's wiki](https://github.com/vanillabp/camunda7-adapter/wiki/Cockpit-Tasklist-and-Admin).

## How it works

|                                            File                                            |                             Role                             |
|--------------------------------------------------------------------------------------------|--------------------------------------------------------------|
| `loan-approval/src/main/resources/loan-approval/processes/<adapter-id>/loan_approval.bpmn` | two end events, one with work in front of it and one without |
| `.../loanapproval/WorkflowTaskHandler.java`                                                | the `@WorkflowEnded` method, next to the tasks               |
| `.../loanapproval/Service.java`                                                            | closes the business case, in business terms                  |
| `.../loanapproval/model/Aggregate.java`                                                    | when, how and where the workflow ended                       |
| `loan-approval/src/test/.../LoanApprovalIT.java`                                           | one test per end, including the end nothing precedes         |

The order of events: the workflow reaches an end event, and the BPMS reports the end. VanillaBP
loads the aggregate and calls the method, and the aggregate is saved. On an embedded engine
that happens in the transaction which ends the workflow. On a remote one the notification
arrives afterwards. That is why it arrives at least once, and why nothing in the model waits
for it.

The annotation is optional, and a model without it pays nothing. An adapter attaches its
listener only where a method exists.

## Documentation

- [Workflow tasks](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-tasks): what a BPMS reports about the end of a workflow, and what each one can tell apart
- [Workflow aggregates](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-aggregates): why the closing time belongs onto the aggregate
- [Wire up a task](https://github.com/vanillabp/spi-for-java/wiki/Wiring-a-task): the contract this method shares with a `@WorkflowTask`
- the wiki of the [BPMS adapter](https://github.com/vanillabp/adapter-platform-integration/wiki/BPMS-adapters) you use: whether it names the end event and whether it reports a cancelled workflow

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

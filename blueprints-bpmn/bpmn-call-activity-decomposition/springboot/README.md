![Header](./readme/vanillabp-headline.png)

# Call activities to reduce complexity

[![Apache License V.2](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](./LICENSE)

A process grows until its diagram no longer fits on a screen. A call activity is the way out. A
section of the model moves into a process of its own, and the calling process points at it.
This blueprint shows what that costs in code, which is nothing. It also shows the one thing the
model has to carry, so that both process instances stay one business case.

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

![The loan approval process, calling the risk assessment](docs/loan_approval.png)

![The called process: the risk assessment](docs/risk_assessment.png)

The loan approval of the base blueprint, with the risk assessment moved out. The calling
process rates the request, hands over to `risk_assessment`, and decides once it comes back. The
called process does the two checks the decision needs.

The BPMS (business process management system) runs a call activity, not your code. There is no
`@WorkflowTask` method for it and no `ProcessService` call. The engine starts an instance of
the called process, waits for it to end, and then moves the calling token on. Splitting a model
this way changes only the BPMN.

Both processes work on one workflow aggregate. Whatever a split-off section does could just as
well be drawn into the calling model. So it is the same business case, and there is nothing to
copy or keep in sync. `checkCollateral` and `checkDebtRatio` write onto the loan approval.
`decideOnLoan` reads what they wrote, as if it had all happened in one diagram.

One annotation declares both processes:

```java
@WorkflowService(
    workflowAggregateClass = Aggregate.class,
    bpmnProcess = @BpmnProcess(bpmnProcessId = "loan_approval"),
    secondaryBpmnProcesses = @BpmnProcess(bpmnProcessId = "risk_assessment"))
```

`secondaryBpmnProcesses` names every process except the one the application starts. Put called
processes there, not into the `bpmnProcess` of a class of their own. VanillaBP builds one
`ProcessService` per workflow aggregate class, so exactly one process is the one
`startWorkflow` starts. If a second workflow service class on the same aggregate declared the
called process as its `bpmnProcess`, that choice would be a coin flip. So the boot fails and
names both classes and both processes. A second class for the same aggregate is fine, as long
as it declares the same `bpmnProcess`.

This blueprint has such a second class. The called process is a section of the loan approval,
so its tasks get a package of their own, `riskassessment`. Its `WorkflowTaskHandler` holds
`checkCollateral` and `checkDebtRatio` and declares the same processes as the main handler:

```java
@WorkflowService(
    workflowAggregateClass = Aggregate.class,
    bpmnProcess = @BpmnProcess(bpmnProcessId = "loan_approval"),
    secondaryBpmnProcesses = @BpmnProcess(bpmnProcessId = "risk_assessment"))
public class WorkflowTaskHandler {
```

The secondary process has to be named in this class as well. VanillaBP wires the tasks of a
process to the classes which declare it. Without it, the boot says that `checkCollateral` has
no method. This is how a large workflow is split by its sections, while it stays one workflow
with one `ProcessService`.

The call activity carries no input mapping. That is worth a sentence, because it used to need
one. VanillaBP finds the workflow aggregate of a task by the handle the engine keeps on the
process instance. A called instance is a new one, and it does not get that handle by itself.
Which handle it is depends on the engine. So the adapter ties the two instances together, not
the model. On Camunda 7 the business key carries the aggregate's ID, and VanillaBP passes it on
while deploying. On Camunda 8 the ID travels as a process variable, and
`propagateAllParentVariables` is the engine's default.

So the model says nothing about identity on either engine, and that is what a blueprint should
show. The difference between the two engines is what the adapter does, not what you have to
write.

The same holds for an iteration. If the call activity stood inside a multi-instance element, a
task in the called process would learn the iteration of its caller. It asks with
`@MultiInstanceElement`, `@MultiInstanceIndex` or `@MultiInstanceTotal` and the ID of the
caller's element, and nothing is modelled for it. That works as long as both processes work on
the same workflow aggregate, as they do here. A called process with an aggregate of its own runs
a business case of its own and learns nothing about its caller. The wikis of
[Camunda 7](https://github.com/vanillabp/camunda7-adapter/wiki/Configuration#the-iteration-a-called-process-runs-in)
and [Camunda 8](https://github.com/vanillabp/camunda8-adapter/wiki/Deviations#multi-instance-has-no-loop-cardinality)
say what each adapter does for it.

That ID is also the only part of the aggregate the BPMS gets to see. `Aggregate` carries
`@NoSyncWithBPMS`, and not one attribute carries `@SyncWithBPMS`. No expression of either model
reads an attribute. The call activity maps nothing in and nothing back, and none of the
sequence flows has a condition. A split model does not need the data, it needs the handle.

Splitting a large model into parts is one of the two reasons to split a model, and the only one
a call activity is for. A process used by several different parent processes would need a
workflow aggregate of its own. VanillaBP answers that case differently. Model the other process
as a collapsed pool and start it from a service task. Then the two stay separate business cases
with separate data. The
[SPI documentation](https://github.com/vanillabp/spi-for-java/wiki/Call-activities) puts both
situations side by side.

## Delta to the base blueprint

Compared to [`module-single`](https://github.com/vanillabp-blueprints/module-single-springboot):

|                        File                         |                                                   What is different                                                    |
|-----------------------------------------------------|------------------------------------------------------------------------------------------------------------------------|
| `loan_approval.bpmn`                                | a call activity pointing at `risk_assessment`, and a task after it using the result                                    |
| `risk_assessment.bpmn`                              | new: the called process, two service tasks between a plain start and end event                                         |
| `WorkflowTaskHandler.java`                          | `secondaryBpmnProcesses` names the called process                                                                      |
| `riskassessment/WorkflowTaskHandler.java`           | new: the tasks of the called process, in a class of their own which declares the same processes                        |
| `Aggregate.java`                                    | what the called process writes, the decision made from it, and `@NoSyncWithBPMS` on the class                          |
| `Service.java`                                      | the two checks of the risk assessment and the decision after it                                                        |
| `loan-approval.yaml`, `LoanApprovalProperties.java` | the two numbers the checks and the decision use                                                                        |
| `LoanApprovalIT.java`                               | asserts across the call activity: the calling process is started, and the result of the called one is on the aggregate |

Both BPMN files are in the same directory of the workflow module and are deployed together. A
called process belongs to the module which owns it. It is not a module of its own.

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

This is the URL that starts a loan approval:

```
http://localhost:8080/loan-approval/api/start?amount=5000
```

The log shows the calling and the called process working on one loan approval. Nothing marks
the border between them:

```
Loan approval '4d0e…' started
Credit rating of loan approval '4d0e…' is 50
Collateral of loan approval '4d0e…' is worth 3000
Debt ratio of loan approval '4d0e…' is 10%
Loan approval '4d0e…' was approved (rating 50, debt ratio 10%, collateral 3000)
```

An amount of 30000 gets just as good a rating, but takes the debt ratio past the configured
maximum. The calling process makes that decision from what the called one found:

```
Loan approval '92a5…' was rejected (rating 100, debt ratio 60%, collateral 18000)
```

The result of a run is at

```
http://localhost:8080/loan-approval/api/{loanRequestId}
```

Both numbers the checks use are in the module's own configuration
(`loan-approval/src/main/resources/loan-approval/loan-approval.yaml`).

Camunda 7 serves its own web applications, and the `camunda7` profile of this blueprint
configures a user for them. They are worth a look for a call activity: the calling instance
stands in it while a second instance runs the called process, and the two are linked in both
directions. Where they are served and how to log in is in the
[adapter's wiki](https://github.com/vanillabp/camunda7-adapter/wiki/Cockpit-Tasklist-and-Admin).

## How it works

|                                             File                                             |                                                    Role                                                    |
|----------------------------------------------------------------------------------------------|------------------------------------------------------------------------------------------------------------|
| `loan-approval/src/main/resources/loan-approval/processes/<adapter-id>/loan_approval.bpmn`   | the calling process: the call activity and the task using its result                                       |
| `loan-approval/src/main/resources/loan-approval/processes/<adapter-id>/risk_assessment.bpmn` | the called process, started by nobody but the call activity                                                |
| `.../loanapproval/WorkflowTaskHandler.java`                                                  | the tasks of the calling process, and the `@WorkflowService` which declares both processes                 |
| `.../loanapproval/riskassessment/WorkflowTaskHandler.java`                                   | the tasks of the called process, declaring the same processes                                              |
| `.../loanapproval/Service.java`                                                              | the business code, which does not know that two processes are involved                                     |
| `.../loanapproval/model/Aggregate.java`                                                      | the one aggregate, `@NoSyncWithBPMS` on it, and a comment per attribute which says which process writes it |
| `loan-approval/src/test/.../LoanApprovalIT.java`                                             | starts the calling process and waits for the decision, across the call activity                            |

The order of events: `retrieveCreditRating` runs in the calling process. The engine starts
`risk_assessment` and passes the aggregate's ID along. The two checks of the called process run
as ordinary workflow tasks. The called process ends, the call activity completes, and
`decideOnLoan` reads the result. Every one of those tasks is a transaction of its own. The
aggregate is loaded and saved around each of them.

Nothing in the business code says which process it serves. That property is worth keeping. A
section moved into a called process today can move back into the calling model tomorrow, and
only the BPMN files and the declarations of the secondary process change.

## Documentation

- [Call activities](https://github.com/vanillabp/spi-for-java/wiki/Call-activities): decomposition and reuse, and why they are modelled differently
- [Wire up a process](https://github.com/vanillabp/spi-for-java/wiki/Wiring-a-process): `@WorkflowService`, `@BpmnProcess` and what `secondaryBpmnProcesses` is for
- [Workflow aggregates](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-aggregates): one aggregate per business case, and why there are no process variables
- [Sharing workflow-aggregate data](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-aggregates#fine-grained-control-over-attributes-synchronized-to-the-bpms): `@SyncWithBPMS`, `@NoSyncWithBPMS`, and what a BPMS gets to see
- [Digging into call activities](https://github.com/vanillabp/adapter-platform-integration/wiki/Viewing-workflows#digging-into-call-activities): following a workflow across a call activity
- the wiki of the [BPMS adapter](https://github.com/vanillabp/adapter-platform-integration/wiki/BPMS-adapters) you use: how that engine identifies a called process instance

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

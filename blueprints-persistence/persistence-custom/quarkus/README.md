![Header](./readme/vanillabp-headline.png)

# A persistence of your own

[![Apache License V.2](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](./LICENSE)

VanillaBP serves the persistence technologies the platform knows. This blueprint is for the
case where it does not know yours: an event store, a ledger, a message producer, a service
behind an API. The application then answers four questions itself. This is what the answers
look like. A delta on top of `module-single`.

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

There is no database here at all, not even for the framework. The store is a map. So the code
is about the contract and not about a technology.

## What this blueprint shows

![The loan approval process](docs/loan_approval.png)

The loan approval of the base blueprint, unchanged: one service task, started through a GET
request, and an aggregate the task fills. Everything below it changed. The first thing to look
at: the aggregate class names no persistence at all. Its one annotation, `@NoSyncWithBPMS`, is
about the BPMS (business process management system), not about storage. No expression in this
model reads the aggregate. So only the loan request id is handed over, which VanillaBP needs to
find the workflow again.

Four beans, and you need all of them:

|             Bean             |                          What it answers                          |           The SPI           |
|------------------------------|-------------------------------------------------------------------|-----------------------------|
| `persistence/UnitOfWork`     | in which transaction VanillaBP may do its work                    | `TransactionRunner`         |
| `persistence/AggregateStore` | how the workflow aggregate is saved and loaded                    | `AggregatePersistenceAware` |
| `persistence/PhaseTwoStore`  | where "this workflow still has to be started" is kept until it is | `PhaseTwoOutbox`            |
| `persistence/DeliveryLog`    | which task deliveries were already processed                      | `TaskDeliveryLog`           |

**Start with the unit of work.** The platform's transaction exists here in any case, and that
is exactly the trap. It would commit while the store of this application, which the platform
does not manage, commits on its own. So the application contributes its unit of work, and
VanillaBP uses that one instead. It resolves it per aggregate: first a `TransactionRunnerAware`
bean for a specific aggregate, second a plain `TransactionRunner` bean, last the platform's own
runner. The boot names the winner:

```
Workflow aggregate 'blueprint.workflowmodule.loanapproval.model.Aggregate' (BPMN process
'loan_approval' of workflow module 'loan-approval') is processed in the transaction of:
the TransactionRunner bean
'blueprint.workflowmodule.loanapproval.persistence.UnitOfWork' of the application
```

**VanillaBP may ask the unit of work to run something right before it commits.** In phase one a
remote BPMS is asked whether an operation still makes sense, for example whether the task is
still there. That answer can be out of date before VanillaBP acts on it. So the adapter hands
the check to the runner of the aggregate. `TransactionRunner#beforeCommit` has a default which
runs the check at once. This blueprint's `UnitOfWork` uses that default. It is correct, and the
window stays as wide as it was before. A unit of work with its own pre-commit hook implements
the method and registers the check there.

**The three stores enlist in that unit of work**, and that part is easy to get wrong. A write
goes into a buffer of the running unit of work. It reaches the store itself when that unit of
work commits. Writing straight into the map would look correct until the first rollback. Then
you get an aggregate of a business case which never happened, an outbox entry for a workflow
nobody wanted, and a delivery record for work which was undone. The last one is the worst. The
repetition which would have fixed it is answered from the record and never runs.

**Where the other blueprints write `@Transactional`, this one opens the unit of work itself.**
An annotation of the platform would open a transaction which this application's store is not
part of. And VanillaBP refuses to start a workflow when the unit of work it asks about is not
open. So `Service#request` wraps its work in `UnitOfWork`. The methods a task handler calls
wrap nothing, exactly as everywhere else.

**In memory means: gone after a restart.** That is on purpose. This blueprint is the reference
for the contract, not for operations, and the test proves the contract. The javadoc of each
bean names what a durable store adds: retrying a failed dispatch with a backoff, dispatching
entries again after a restart, keeping dispatched entries for a while instead of deleting them,
blocking an entry which keeps failing, and dropping delivery records after a retention period.

**Two methods of `TaskDeliveryLog` matter as soon as a store deletes records.** This blueprint
deletes nothing, so it implements neither of them. Both have a default which does nothing, and
a durable store adds them:

- `stillOpen(deliveryKey)`. VanillaBP calls it when the BPMS hands out a task again and the
  record says that the task is still open. The retention of that record then counts from this
  call, not from the moment the handler ran. Without it, the record of a task which stays open
  longer than `vanillabp.delivery.retention` is deleted while the task is still open. The next
  repeated delivery finds no record and runs the handler a second time. The BPMS hands out an
  open task each time it renews its lock. So do not write on every call. Remember the keys and
  refresh their records together, for example from the timer which deletes the old ones.
- `releaseRecordsOf(workflowModuleId, bpmnProcessId, workflowAggregateId, recordedBefore)`.
  VanillaBP calls it when a workflow ended, and only if `vanillabp.delivery.release-on-workflow-end`
  is switched on. It runs in the unit of work of that notification, so it enlists like every
  other write here. Delete only records written before `recordedBefore`, because a second
  workflow on the same aggregate may have written its own ones since. Keep the rows about the
  start of a workflow (`recordKind` `WORKFLOW_START`). They have a retention of their own.
  Without this method, the records stay until the retention has passed. If the switch is on,
  the start then writes a warning which names this store and the property.

[How long a delivery is remembered](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-tasks#how-long-a-delivery-is-remembered)
explains the switch, the retention and what neither of them covers.

**Camunda 7 is missing on purpose.** Its engine is embedded and needs a relational database,
and this blueprint has none. So this is one of two blueprints with a single engine, and a
cluster has to run for every build.

## Delta to the base blueprint

Compared to [`module-single`](https://github.com/vanillabp-blueprints/module-single-quarkus):

|                                         File                                          |                                     What is different                                      |
|---------------------------------------------------------------------------------------|--------------------------------------------------------------------------------------------|
| `.../loanapproval/model/Aggregate.java`                                               | a plain class: no entity, no column, nothing naming a database                             |
| `.../loanapproval/model/AggregateRepository.java`                                     | deleted, together with the persistence dependency of the workflow module                   |
| `.../loanapproval/persistence/UnitOfWork.java`                                        | new: the transaction VanillaBP runs its work in, and the hooks the stores enlist with      |
| `.../loanapproval/persistence/AggregateStore.java`                                    | new: how the aggregate is saved and loaded                                                 |
| `.../loanapproval/persistence/PhaseTwoStore.java`                                     | new: the outbox for the second phase of a workflow start                                   |
| `.../loanapproval/persistence/DeliveryLog.java`                                       | new: what was already delivered                                                            |
| `.../loanapproval/Service.java`                                                       | opens the unit of work itself instead of carrying `@Transactional`                         |
| `.../loanapproval/Workflow.java`                                                      | no `@Transactional`: the unit of work which counts is the one `Service` opens              |
| `loan-approval/src/test/.../LoanApprovalIT.java`                                      | counts what VanillaBP did with the unit of work, and checks that a rollback leaves nothing |
| `pom.xml`, `*/pom.xml`                                                                | no persistence dependency at all, and only the `camunda8` profile                          |
| `application.yaml`                                                                    | no data source and no database settings, in the application and in the test                |
| `application-camunda7.yaml`, `application-operaton.yaml`, `application-cibseven.yaml` | deleted, in the application and in the test: the blueprint runs on Camunda 8 only          |
| `processes/camunda7/`, `processes/operaton/`, `processes/cibseven/`                   | deleted, with the BPMN files of those engines                                              |

Everything else is the base blueprint, file for file: the process, the wiring classes, the API,
the module's own configuration, the test harness.

## Running it

Requires a JDK 21 or newer, Docker and a Camunda 8 cluster, because Camunda 8 is a remote
engine:

```bash
mvn install verify
```

The address of the cluster and everything else specific to that engine are in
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

`camunda8` is the only profile, and it is active by default, so there is no `-P` to remember.
That profile also loads `application-camunda8.yaml`. The Maven profile makes the config profile
of the same name the parent of the profile the application runs in. So the engine is named
once, and the build, the tests and running the application all follow it. There is nothing else
to install: no database, and no container except the cluster.

Start the application:

```bash
mvn -pl application quarkus:dev
```

`quarkus:dev` opens a debug port, 5005. If a second application runs in dev mode on the same
machine, both want that port. Start the second one with `-Ddebug=false`, or give it a port of
its own with `-Ddebug=5006`.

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

It answers with the ID of the loan request and logs the URL which shows the result:

```
Loan approval '0f7c…' started
Credit rating of loan approval '0f7c…' is 50
Show the result -> http://localhost:8080/loan-approval/api/0f7c…
```

Restart the application and the loan approval is gone. That is the honest result of a store in
memory.

## How it works

|                        File                        |                                         Role                                         |
|----------------------------------------------------|--------------------------------------------------------------------------------------|
| `.../loanapproval/persistence/UnitOfWork.java`     | opens, commits and rolls back the application's transaction; counts it for the test  |
| `.../loanapproval/persistence/AggregateStore.java` | saves and loads the aggregate, buffered until the unit of work commits               |
| `.../loanapproval/persistence/PhaseTwoStore.java`  | keeps the scheduled second phase and hands it to VanillaBP's router after the commit |
| `.../loanapproval/persistence/DeliveryLog.java`    | remembers processed deliveries so a repeated one is not run twice                    |
| `.../loanapproval/model/Aggregate.java`            | the workflow aggregate, a plain class                                                |
| `.../loanapproval/Service.java`                    | the business code; opens the unit of work for what the API calls                     |
| `.../loanapproval/Workflow.java`                   | what the application tells the process; the only class using `ProcessService`        |
| `.../loanapproval/WorkflowTaskHandler.java`        | what the process tells the application: `@WorkflowService`, `@WorkflowTask`          |
| `loan-approval/src/test/.../LoanApprovalIT.java`   | three tests: the happy path, the counters, and the rollback                          |

What happens when somebody requests a loan: `Service` opens a unit of work and tells `Workflow`
that a loan was requested. Inside it, VanillaBP saves the aggregate through `AggregateStore`.
It schedules the second phase of the start through `PhaseTwoStore`, because the engine is
remote and cannot join a transaction here. The commit makes both visible and hands the
scheduled call back to VanillaBP. VanillaBP talks to the engine and writes the result, in a
unit of work it opens itself, on its own thread. When the BPMS then delivers the service task,
VanillaBP opens another one. It records the delivery, loads the aggregate, calls the handler
and saves the aggregate again.

Three units of work for one workflow, all of them owned by this application. The test counts
them. That is the only way to see the difference, because a workflow which simply works looks
the same when something else commits.

## Documentation

- [Aggregate persistence](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-aggregates#aggregate-persistence): the interface, how an implementation is selected, and what VanillaBP guarantees around the calls
- [Workflow aggregates](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-aggregates): why there are no process variables, and the table of what a crash leaves behind per store
- [Configure the transaction outbox](https://github.com/vanillabp/adapter-platform-integration/wiki/Quarkus-integration#configure-the-transaction-outbox): what an outbox has to guarantee, and what a store of your own has to keep
- [What VanillaBP remembers about delivered tasks](https://github.com/vanillabp/adapter-platform-integration/wiki/Quarkus-integration#what-vanillabp-remembers-about-delivered-tasks): the third store and why it exists
- [Workflow modules](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-modules): what a workflow module is, its ID, and where its BPMN files are looked for
- the wiki of the [BPMS adapter](https://github.com/vanillabp/adapter-platform-integration/wiki/BPMS-adapters) you use: how a BPMN task has to be modelled for that engine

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

        https://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software distributed under the
License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND,
either express or implied. See the License for the specific language governing permissions
and limitations under the License.

![Header](./readme/vanillabp-headline.png)

# Workflow aggregates in MongoDB

[![Apache License V.2](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](./LICENSE)

An application does not need a relational database to run VanillaBP. This blueprint proves it.
It is the same loan approval as the base blueprint, with the workflow aggregate in MongoDB and
no data source anywhere in the project. A delta on top of `module-single`.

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

It is more than a swapped repository, because of the count. A workflow needs **three** stores,
and all three of them move.

## What this blueprint shows

![The loan approval process](docs/loan_approval.png)

The loan approval of the base blueprint, unchanged: one service task, started through a GET
request, and an aggregate the task fills. The point here is not the process. It is the
database.

The three stores of a workflow, and where they are:

|           Store            |                                        What it is for                                        |        Where it lives        |
|----------------------------|----------------------------------------------------------------------------------------------|------------------------------|
| the workflow aggregate     | the state of the business case, your own data                                                | collection `LOAN_APPROVAL`   |
| the phase-two outbox       | makes a workflow start on a remote BPMS (business process management system) survive a crash | `vanillabp-phase-two-outbox` |
| the log of delivered tasks | keeps a repeated delivery from running a handler twice                                       | `vanillabp-task-deliveries`  |

Only the first one is written by this application's code. The other two belong to VanillaBP,
and they follow the aggregate. Declaring the repository as a MongoDB one moves them. No
property says it. So an application which stores its aggregate in MongoDB but keeps a data
source around for "the framework" has misunderstood something. There is nothing left to put in
there.

**The log of delivered tasks shrinks by age, unless you let it shrink earlier.** By default a
record is deleted when the retention has passed, seven days after the BPMS last handed its task
out (`lastSeenAt`). A task which stays open keeps its record, because every new delivery of it
moves that moment forward. Setting `vanillabp.delivery.release-on-workflow-end` to `true`
deletes the records of a workflow as soon as it ends. It works for the whole application, or for
one workflow module under `vanillabp.workflow-modules.<id>.delivery`. It is `false` by default,
because it costs something. VanillaBP then asks the BPMS to report the end of every process of
the module, and the transaction of that report runs one more delete. What you get for it: the
collection does not grow with every workflow which ended. This blueprint leaves it off.
[How long a delivery is remembered](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-tasks#how-long-a-delivery-is-remembered) has the details.

**One class more than the base blueprint, and it is the interesting one.**
`config/MongoTransactions` defines a `MongoTransactionManager`. With a relational database the
platform contributes a manager itself. For MongoDB it does not, on purpose. A MongoDB
transaction requires the deployment to be a **replica set**, and no framework can know whether
yours is one. So the application says it, and VanillaBP asks for it while starting up instead
of assuming it. The boot names the answer, one line per aggregate:

```
Workflow aggregate 'blueprint.workflowmodule.loanapproval.model.Aggregate' (BPMN process
'loan_approval' of workflow module 'loan-approval') is processed in the transaction of: the
transaction manager of the application ('org.springframework.data.mongodb.MongoTransactionManager')
```

Read that line. It says which transaction everything VanillaBP does with this aggregate runs
in. Loading it, the `@WorkflowTask` method, saving it, the outbox entry and the delivery record
either all commit or none of them do. Without the manager the application does not start, and
the message names the ways out. On a standalone MongoDB it starts and warns, because every
transactional write will fail there.

**Camunda 7 is missing on purpose.** Its engine is embedded and needs a relational database,
and this blueprint has none. You can run the two together, and then the engine and the
aggregate commit separately. That compromise is worth knowing about, but a blueprint about
MongoDB should not show it. So this is the first blueprint with a single engine, and a cluster
has to run for every build.

**The counter-check is in the test**, because the happy path proves nothing here.
`LoanApprovalIT#aFailedStartLeavesNothingBehind` rolls the transaction back after a workflow
was started. It asserts that neither the aggregate nor the outbox entry survived. Before the
framework's MongoDB stores learned to write through the same session, the second half of that
assertion failed.

## Delta to the base blueprint

Compared to [`module-single`](https://github.com/vanillabp-blueprints/module-single-springboot):

|                                         File                                          |                                                       What is different                                                        |
|---------------------------------------------------------------------------------------|--------------------------------------------------------------------------------------------------------------------------------|
| `.../loanapproval/model/Aggregate.java`                                               | a document in a collection instead of an entity in a table, and no column declarations                                         |
| `.../loanapproval/model/AggregateRepository.java`                                     | a MongoDB repository. It also moves the other two stores to MongoDB                                                            |
| `.../loanapproval/config/LoanApprovalAutoConfiguration.java`                          | `@EnableMongoRepositories` instead of the entity scan and the JPA repositories                                                 |
| `.../loanapproval/config/MongoTransactions.java`                                      | new: the transaction manager MongoDB needs and the platform does not define                                                    |
| `application/src/main/resources/application.yaml`                                     | a MongoDB URI instead of a data source                                                                                         |
| `application/src/main/resources/application-camunda8.yaml`                            | new: the address of the cluster, loaded by the profile of that engine                                                          |
| `MongoDbForTests.java`                                                                | new, in the tests of the module and of the application: the MongoDB the tests talk to, started as a replica set in a container |
| `loan-approval/src/test/.../LoanApprovalIT.java`                                      | the counter-check that a rolled-back start leaves nothing behind                                                               |
| `pom.xml`, `*/pom.xml`                                                                | `spring-boot-starter-data-mongodb` instead of JPA, no H2, and only the `camunda8` profile                                      |
| `loan-approval/src/test/resources/application.yaml`                                   | no data source: `MongoDbForTests` points the client at its container                                                           |
| `application-camunda7.yaml`, `application-operaton.yaml`, `application-cibseven.yaml` | deleted, in the application and in the test: the blueprint runs on Camunda 8 only                                              |
| `processes/camunda7/`, `processes/operaton/`, `processes/cibseven/`                   | deleted, with the BPMN files of those engines                                                                                  |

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
That profile also loads `application-camunda8.yaml`. The Maven profile sets the Spring profile
of the same name. So the engine is named once, and the build, the tests and running the
application all follow it. The tests bring their own MongoDB: a container, started as a replica
set. That is why nothing in the test configuration says where the database is.
`MongoDbForTests` names the image it runs, `mongo:8.2`, so a test run says which MongoDB it ran
against. The version is not 8.0, because MongoDB 8.0 refuses to start on a Linux kernel 6.19 or
newer ([SERVER-121912](https://jira.mongodb.org/browse/SERVER-121912)). The container stops at
once, and the failing test says nothing about the reason. If your machine needs another
version, name it on the command line, not in the file:

```bash
mvn -Dmongodb.image=mongo:7.0 install verify
```

To run the application against a MongoDB of your own, point `spring.data.mongodb.uri` at it.
Make sure it is a replica set:

```yaml
spring:
  data:
    mongodb:
      uri: mongodb://localhost:27017/loan-approval?replicaSet=rs0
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

It answers with the ID of the loan request and logs the URL which shows the result:

```
Loan approval '0f7c…' started
Credit rating of loan approval '0f7c…' is 50
Show the result -> http://localhost:8080/loan-approval/api/0f7c…
```

The collections are worth a look while it runs. `LOAN_APPROVAL` holds the aggregate.
`vanillabp-phase-two-outbox` holds the entry which made the start safe against a crash. It is
marked `DONE` after it was dispatched, and deleted later. `vanillabp-task-deliveries` holds the
record of the task the BPMS handed over.

## How it works

|                                          File                                          |                                     Role                                      |
|----------------------------------------------------------------------------------------|-------------------------------------------------------------------------------|
| `.../loanapproval/model/Aggregate.java`                                                | the workflow aggregate, a document keyed by the loan request ID               |
| `.../loanapproval/model/AggregateRepository.java`                                      | how it is stored and loaded, for the application and for VanillaBP            |
| `.../loanapproval/config/MongoTransactions.java`                                       | the transaction manager everything VanillaBP does with the aggregate runs in  |
| `.../loanapproval/Service.java`                                                        | the business code; unchanged from the base blueprint                          |
| `.../loanapproval/Workflow.java`                                                       | what the application tells the process; the only class using `ProcessService` |
| `.../loanapproval/WorkflowTaskHandler.java`                                            | what the process tells the application: `@WorkflowService`, `@WorkflowTask`   |
| `loan-approval/src/main/resources/loan-approval/processes/camunda8/loan_approval.bpmn` | the process: start event, service task, end event                             |
| `loan-approval/src/test/.../MongoDbForTests.java`                                      | the MongoDB of the tests, one container per JVM, started as a replica set     |
| `loan-approval/src/test/.../LoanApprovalIT.java`                                       | the happy path, and the proof that a rolled-back start leaves nothing behind  |
| `application/src/main/resources/application.yaml`                                      | the MongoDB URI, and no data source                                           |
| `application/src/main/resources/application-camunda8.yaml`                             | the address of the cluster, loaded by the profile of that engine              |

The order of events is the one of the base blueprint. What changed is who owns the transaction
around it. Starting a workflow on a remote BPMS happens in two phases. The application's
transaction stores the aggregate and an outbox entry. After the commit, VanillaBP tells the
engine and writes the result back, on a thread of its own where it opens a transaction itself.
Both of those transactions are now the MongoDB one. So the outbox keeps its promise of all or
nothing in a MongoDB application as well. The second test holds this in place.

A detail worth copying: the container of the tests is a plain `@Configuration` class. The test
of the workflow module names it with `@Import`, because the test application of a module scans
nothing. The application finds its copy with its component scan. The shared harness classes
know nothing about MongoDB, and they do not have to.

## Documentation

- [Aggregate persistence](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-aggregates#aggregate-persistence): the persistence technologies served out of the box, and what VanillaBP guarantees around loading and saving
- [Workflow aggregates](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-aggregates): why there are no process variables, and the table of what a crash leaves behind per store
- [Configure the transaction outbox](https://github.com/vanillabp/adapter-platform-integration/wiki/Spring-Boot-integration#configure-the-transaction-outbox): the MongoDB store, its collection, its properties and the replica-set condition
- [What VanillaBP remembers about delivered tasks](https://github.com/vanillabp/adapter-platform-integration/wiki/Spring-Boot-integration#what-vanillabp-remembers-about-delivered-tasks): the third store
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

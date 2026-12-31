![Header](./readme/vanillabp-headline.png)

# A request which comes twice

[![Apache License V.2](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](./LICENSE)

The caller of an API sends the same request twice, and the workflow starts once. This happens
in every project: the answer got lost, the caller ran into a timeout, or somebody pressed a
button twice.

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

This is a delta on top of
[`module-single`](https://github.com/vanillabp-blueprints/module-single-quarkus). Its
conventions are used here unchanged and not explained again.

## What this blueprint shows

![The loan approval process](docs/loan_approval.png)

The process is the one of `module-single`. What is new happens before it starts. The caller
gives each request a key and sends it in the header `Idempotency-Key`. When it repeats the
request, it sends the same key. `ApiController` hands the key to `IdempotentCalls`, together
with two pieces of code:

```java
return idempotentCalls.onceForKey(
    "loan-approval/start/" + requestId,
    Guarantee.AT_LEAST_ONCE,
    () -> startLoanApproval(requestId, amount),
    () -> loanRequestIdOf(requestId));
```

The first one starts the workflow. It runs for the first request only. The second one answers a
repetition.

- The answer of a repetition is read from the workflow aggregate. Nobody stored the first
  answer. So the aggregate knows the id of the request which created it.
- `ApiController#start` says `@Transactional`, and that is how far the promise reaches. The key,
  the aggregate and the started workflow commit together. After a rollback the key is free
  again, and the next request starts the workflow.
- A request without a key is refused with 400. Nobody could tell it from a new one. The
  generated interface does not check a required header, so `ApiController` does it.
- If the same request is still running, the second one gets 409. The first one may still roll
  back, so there is no answer yet. The caller tries again.
- `Service` and the process know nothing about repetitions. A request which comes twice is a
  matter of the API.

This does not fit when the answer of a call cannot be read again later. An example is a
password which is shown once and stored as a hash. A repetition would find the key and have
nothing to answer.

## Delta to the base blueprint

Compared to [`module-single`](https://github.com/vanillabp-blueprints/module-single-quarkus):

|                               File                               |                                               What is different                                               |
|------------------------------------------------------------------|---------------------------------------------------------------------------------------------------------------|
| `.../loanapproval/ApiController.java`                            | runs the start once per key, answers a repetition, refuses a request without a key, and serves the start form |
| `.../loanapproval/Service.java`                                  | takes the id of the request, and finds the loan approval of a request                                         |
| `.../loanapproval/model/Aggregate.java`                          | `requestId`, the request which started the workflow                                                           |
| `.../loanapproval/model/AggregateRepository.java`                | finds an aggregate by its request                                                                             |
| `loan-approval/openapi/loan-approval.yaml`                       | the start is a POST request with the header `Idempotency-Key`, and there is a start form                      |
| `loan-approval/src/main/resources/loan-approval/start-form.html` | new: the page which plays the caller                                                                          |
| `loan-approval/src/test/.../LoanApprovalIT.java`                 | sends requests twice, over HTTP                                                                               |
| `loan-approval/pom.xml`                                          | generates a client of the API for the test                                                                    |
| `pom.xml`                                                        | the VanillaBP version which brings `IdempotentCalls`                                                          |

## Running it

`IdempotentCalls` comes with VanillaBP 2.1. Until that release is on Maven Central, the build needs
the snapshot repository `https://central.sonatype.com/repository/maven-snapshots/` in your Maven
settings.

Requires a JDK 21 or newer. Camunda 7 is embedded, so nothing else has to run:

```bash
mvn install verify
```

To run it on another BPMS, pick another Maven profile. Not one line of Java changes:

```bash
mvn install verify -Pcamunda8
```

Camunda 8 is a remote engine, so a cluster has to run. Its address is in
`application/src/main/resources/application-camunda8.yaml`, and the test of the module has a
copy.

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
mvn -pl application quarkus:dev
```

`quarkus:dev` opens a debug port, 5005. If a second application runs in dev mode on the same
machine, both want that port. Start the second one with `-Ddebug=false`, or give it a port of
its own with `-Ddebug=5006`.

Open the start form. This is the only URL you need:

```
http://localhost:8080/loan-approval/api/start-form
```

The page plays the caller. The address bar of a browser cannot send a header, but a page can.
It makes one key when it is loaded. Press the button twice, and it sends the same request
twice. Both answers show the same loan request, and each is a link to the result. The log shows
that the workflow started once:

```
Loan approval '0f7c…' started
Show the result -> http://localhost:8080/loan-approval/api/0f7c…
Credit rating of loan approval '0f7c…' is 50
The request for loan approval '0f7c…' came again, so nothing is started
```

Reload the page to get a new key. The next press starts a second workflow.

## How it works

|                               File                               |                                        Role                                         |
|------------------------------------------------------------------|-------------------------------------------------------------------------------------|
| `loan-approval/src/main/resources/loan-approval/start-form.html` | makes the key and sends it with every press of the button                           |
| `.../openapi/loan-approval.yaml`                                 | the contract with the caller: the header, and the answers 200, 400 and 409          |
| `.../loanapproval/ApiController.java`                            | the only class which uses `IdempotentCalls`. It opens the transaction               |
| `.../loanapproval/Service.java`                                  | starts the loan approval, and reads it again for a repetition                       |
| `.../loanapproval/model/Aggregate.java`                          | keeps the id of the request                                                         |
| `loan-approval/src/test/.../LoanApprovalIT.java`                 | proves it: one key, two keys, no key, two requests at the same time, and a rollback |

`ApiController#start` opens the transaction. `IdempotentCalls` reserves the key in it. The first
request then runs `startLoanApproval`, and `Service#request` stores the aggregate and starts the
workflow as in `module-single`. `Service` joins the transaction which is already open. A
repetition finds the key and runs `loanRequestIdOf`, which reads the aggregate.

Two equal requests may arrive at the same moment. Both try to reserve the key, and the database
lets one of them win. The other one waits and then gets a `SameCallIsRunningException`. It leaves
`start`, so the transaction rolls back, and a method with `@ServerExceptionMapper` turns it into 409.

`requestId` is unique in the database. A key is kept for a limited time only. A caller which
repeats its request after that time gets an error, and not a second loan.

This blueprint has no login, so the key of the caller is used as it comes. In a real
application, put the name of the caller in front of it, for the key and for `requestId`.

## Documentation

- [Calls which come twice](https://github.com/vanillabp/adapter-platform-integration/wiki/Calls-which-come-twice): the two guarantees, calls to other systems, how long a key is kept, and when all of this does not fit
- [Workflow aggregates](https://github.com/vanillabp/adapter-platform-integration/wiki/Workflow-aggregates): why there are no process variables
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

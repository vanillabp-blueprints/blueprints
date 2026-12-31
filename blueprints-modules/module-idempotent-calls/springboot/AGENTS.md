# module-idempotent-calls

An API whose caller sends the same request twice, and the workflow starts once. The caller names
the request with the header `Idempotency-Key`, and `IdempotentCalls` of VanillaBP recognises the
repetition. A delta on top of `module-single`.

Read
[the organisation-wide AGENTS.md](https://raw.githubusercontent.com/vanillabp-blueprints/.github/main/AGENTS.md)
first. It has the procedure, the reference structure and the list of things never to do.

## Placeholders

Replace all of these consistently. They are the same in every blueprint, except the Maven
coordinates, which carry the name of the blueprint.

|                         Placeholder                         |                                                                                 Meaning                                                                                 |
|-------------------------------------------------------------|-------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `blueprint.workflowmodule`                                  | base package                                                                                                                                                            |
| `blueprint.application`                                     | package of the application, not above the workflow module                                                                                                               |
| `loanapproval`                                              | use case identifier, Java package                                                                                                                                       |
| `loan-approval`                                             | use case identifier, kebab case: workflow module ID, resource directory, REST path, Maven module, configuration file name                                               |
| `loan_approval`                                             | BPMN process ID                                                                                                                                                         |
| `LoanApproval`                                              | use case identifier, CamelCase: the start of class names, for example `LoanApprovalProperties`, `LoanApprovalIT` or the interface `LoanApprovalApi` the build generates |
| `LOAN_APPROVAL`                                             | use case identifier, upper snake case: table and collection names, and the start of other names in upper case                                                           |
| `io.vanillabp.blueprint.module-idempotent-calls-springboot` | Maven groupId of every POM of this blueprint                                                                                                                            |
| `module-idempotent-calls`                                   | Maven artifactId of the root POM                                                                                                                                        |

## Core files

|                                     File                                      |                                                    Why it matters                                                     |
|-------------------------------------------------------------------------------|-----------------------------------------------------------------------------------------------------------------------|
| `loan-approval/src/main/java/.../loanapproval/ApiController.java`             | `IdempotentCalls#onceForKey` around the start, in one `@Transactional` method. The ONLY class using `IdempotentCalls` |
| `loan-approval/src/main/java/.../loanapproval/Service.java`                   | takes the id of the request, and finds the loan approval of a request                                                 |
| `loan-approval/src/main/java/.../loanapproval/model/Aggregate.java`           | `requestId`, unique. A repetition is answered from here                                                               |
| `loan-approval/src/main/java/.../loanapproval/model/AggregateRepository.java` | `findByRequestId`                                                                                                     |
| `loan-approval/src/main/resources/loan-approval/openapi/loan-approval.yaml`   | the header `Idempotency-Key` is required, and the answers 400 and 409 are part of the contract                        |
| `loan-approval/src/test/java/.../LoanApprovalIT.java`                         | plays the caller over HTTP: one key, two keys, no key, two requests at the same time, and a rollback                  |

## Boilerplate files

|                               File                               |                                                   Purpose                                                    |
|------------------------------------------------------------------|--------------------------------------------------------------------------------------------------------------|
| `pom.xml` (blueprint root)                                       | the VanillaBP BOM in a version which has `IdempotentCalls`, 2.1 or newer                                     |
| `loan-approval/pom.xml`                                          | the module as in `module-single`, plus a client of its own API for the test                                  |
| `loan-approval/src/main/resources/loan-approval/start-form.html` | the page which plays the caller in this blueprint. An application with callers of its own needs no such page |
| `docs/loan_approval.png`                                         | the picture of the process the README shows, rendered from the BPMN model                                    |

Everything else is `module-single`.

## Adding this blueprint to an existing project

1. Build `module-single` first, or start from a project which already has a workflow module with
   an API. Import `io.vanillabp:vanillabp-bom` in version 2.1 or newer.
2. Find the endpoint which starts a workflow. Its caller has to send a key which is the same for
   each repetition. Do not make up a key in the application: a key made there is a new one for
   each request, and recognises nothing.
3. Add the header `Idempotency-Key` to the operation in the OpenAPI file, with
   `required: true`, and the answers 400 and 409. Refuse a request without the header with
   `ResponseStatusException`. Do not accept it without protection.
4. Add the id of the request to the workflow aggregate as a unique attribute, and a method to
   the repository which finds the aggregate by it. In a database with a schema of its own, add
   the column and the unique constraint to the migration.
5. Annotate the method of `ApiController` with
   `org.springframework.transaction.annotation.Transactional`. `AT_LEAST_ONCE` needs a running transaction,
   and everything which belongs to the request has to commit in it.
6. Inject `io.vanillabp.integration.spi.IdempotentCalls` into `ApiController` and call
   `onceForKey`. Start the key with what the call does, then the caller, then the key of the
   header. If the application has a login, use the name of the user. If it has none, use what
   identifies the caller, and tell the user of this code that callers share their keys when
   nothing does.
7. Build the answer of a repetition from the aggregate. If the answer cannot be read again from
   anywhere, stop. Then this blueprint does not fit.
8. Turn `SameCallIsRunningException` into 409, outside of the transaction. Never catch it inside
   of the `@Transactional` method, because that transaction has to roll back.
9. Do not send a mail and do not call another system inside of `onceForKey` with
   `AT_LEAST_ONCE`. That work may happen twice. Do it in a task of the process.
10. Generate a client from the OpenAPI file for the test, with the generator library
    `spring-http-interface` and `spring-boot-starter-restclient` in the test scope. Copy `LoanApprovalIT` and adapt it to the use case.

## Verifying

```bash
mvn install verify
```

That runs on Camunda 7, which is embedded and needs no infrastructure. `-Pcamunda8` needs a
running cluster and a configured `vanillabp.adapters.camunda8.rest-address`. Check both before
you report a failure of that profile as a defect of the generated code.

All tests of `LoanApprovalIT` have to pass. `theSameRequestTwiceStartsOneWorkflow` proves the
aspect. If it finds two workflows, the key is not the same for both requests, or the start is
outside of `onceForKey`. `aRepetitionIsSentAwayIfTheFirstRequestIsStillRunning` asks H2 for the
statements which run at the moment. On another database that query has to change.

Do not report success without having run this.

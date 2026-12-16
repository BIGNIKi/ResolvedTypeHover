# Resolved Type Hover

See the inferred return type of a Java method call in IntelliJ IDEA's Quick Documentation.
Hover over a method name in the editor or open Quick Documentation at the call site.

In this example, `attributes` is a `List<AttributeDto>` and `AttributeDto.id()` returns a `UUID`.

```java
var ids = attributes.stream().map(AttributeDto::id).collect(Collectors.toList());
```

| Call | Return type |
| --- | --- |
| `stream()` | `Stream<AttributeDto>` |
| `map(AttributeDto::id)` | `Stream<UUID>` |
| `collect(Collectors.toList())` | `List<UUID>` |

The plugin uses the compile-time type of the expression. Only the return type in the signature changes.
IDEA may show fully qualified class names. If resolution or signature matching fails, IDEA handles the request.

## Installation

Requires Java support in IntelliJ IDEA 2026.3.1 (build 263.8311.190) or a later 263 build.
Open **Settings → Plugins → ⚙ → Install Plugin from Disk** and select
`ResolvedTypeHover-0.1.0-beta.zip`. Install Hover Type Navigator separately for one-click navigation to type declarations.

## Build and test

Use JDK 25. Gradle downloads the target IDE by default. To use a local installation,
set `ideaHome=C:/path/to/idea` in an untracked `local.properties` file.

```powershell
.\gradlew.bat test buildPlugin verifyPluginStructure
```

The integration test runs in an isolated IDE. The installable ZIP is in `build/distributions/`.

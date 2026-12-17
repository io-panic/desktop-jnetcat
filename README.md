# JNetcat

> A small network debugging tool (TCP/UDP client and server) for the command line.

```
jnc [options] [host] [port]     connect as a client
jnc -l [options] <port>         listen as a server
```

Built with Java 21. No installation required: unzip `dist/` and run `jnc.bat` (Windows) or `java -jar lib/jnetcat.jar`.

## Requirements

* Java 21+ (JDK for building, JRE for running)

## Build

```
mvn clean package
```

The distribution is written to `target/dist`:

```
target/dist/
├── jnc.bat
├── conf/
│   ├── options.json     example profile
│   └── quotes.txt       default quotes file for the quote server
└── lib/
    ├── jnetcat.jar
    └── <runtime dependencies>
```

Run the test suite with `mvn test` (JUnit 5, loopback only, ephemeral ports, no sleep/ordering).

## Usage

### Client

```
jnc example.com 80                 TCP client, prints what the server sends (raw)
jnc 8080                           same on 127.0.0.1:8080
jnc -i example.com 80              interactive: lines from stdin are sent, replies are printed
echo "GET / HTTP/1.0" | jnc -i example.com 80
jnc -o hex example.com 80          hexdump of both directions (IN / OUT)
jnc -u -i -t 1000 127.0.0.1 53     UDP client with a 1 second idle timeout
```

### Server

```
jnc -l 9000                        TCP listener, prints incoming data (exits after one connection)
jnc -l -k --server echo 9000       TCP echo server, keeps listening for the next connection
jnc -l -u --server quote 9000      UDP quote server (reads conf/quotes.txt)
jnc -l --server exec 9000          TCP command server: executes received lines (opt-in, see security note)
jnc -l --host 127.0.0.1 9000       bind on a specific interface only
```

### Options

| Option | Description |
|---|---|
| `-l`, `--listen` | run as a server (default: client) |
| `-u`, `--udp` | use UDP (default: TCP) |
| `-k`, `--keep` | server: keep listening after a connection ends |
| `-i`, `--interactive` | client: read lines from stdin and send them; closing stdin half-closes the connection |
| `-t`, `--timeout <ms>` | client: connect and read idle timeout (`0` = wait forever). An idle connection is closed when it expires |
| `-o`, `--output <format>` | `raw` (default), `hex`, `silent` |
| `--host <address>` | host to connect to (client) or bind to (server) |
| `--server <kind>` | server handler: `basic` (default), `echo`, `quote`, `exec` (`shell` is accepted as an alias) |
| `--quotes <file>` | quotes file for the quote server (default: `conf/quotes.txt`) |
| `-f`, `--profile <file>` | load defaults from a JSON profile |
| `-h`, `--help` | show help |
| `-V`, `--version` | show version |

Values can be written `--option value`, `--option=value`, `-o value` or `-o=value`.

Exit codes: `0` success, `1` network error (bind, connect...), `2` usage/config error.

## Output formats

* `raw`: received bytes are written verbatim to stdout, no prefix, no added newline. Pipe friendly.
* `hex`: 16 bytes per line, direction prefix, offset, hex and ASCII:
  ```
  OUT 00000000  68 69 0A                                         hi.
  IN  00000000  68 69 0A                                         hi.
  ```
* `silent`: no data output (logs still go to stderr).

Data always goes to stdout and logs go to stderr, so output can be redirected safely.

## Server handlers

| Kind | TCP | UDP | Behaviour |
|---|---|---|---|
| `basic` | yes | yes | listen only: data is displayed, nothing is sent back |
| `echo` | yes | yes | sends back exactly the bytes received |
| `quote` | no | yes | answers every datagram with a random quote from the quotes file |
| `exec` | yes | yes | executes the received text as an OS command and returns its output (stdout + stderr) |

> **Security note**: `--server exec` runs arbitrary commands received over the network. It is opt-in and
> must only be used on trusted networks.

## Profile file (optional)

Any run can be described by a flat JSON file. Every field is optional; missing fields keep their default.
Precedence: built-in defaults < profile file < command line.

```json
{
  "mode": "server",
  "protocol": "tcp",
  "host": "127.0.0.1",
  "port": 10080,
  "serverKind": "echo",
  "output": "hex",
  "soTimeoutMs": 0,
  "keepListening": true,
  "interactive": false
}
```

```
jnc -f conf/options.json
jnc -f conf/options.json -o raw 10081     # CLI overrides the profile
```

Enum values are case insensitive (`"server"` = `"SERVER"`). An unknown field is a configuration error.

## Limits / design notes

* TCP server handles one connection at a time; `-k` makes it accept the next one after the current one ends.
* TCP is a stream: chunks are displayed as they are read, there is no message framing. `-t` closes the
  connection after an idle period.
* UDP has no connection end: a UDP client stops on `-t` timeout, on Ctrl+C or on `close()`. `quote` is UDP only.
* Interactive stdin is line based and sent UTF-8 encoded; binary-safe usage is `raw` output with redirected stdin
  and non-interactive mode.
* No configuration hot reload (restarting a session on file change used to drop the observed connection).

## Project layout

```
src/main/java/com/ioleak/jnetcat/
├── JNetcat.java          entry point: args -> RunConfig -> NetworkTool -> exit code
├── cli/                  argument parsing, help
├── config/               RunConfig (immutable, validated), profile loader
├── core/                 NetworkTool, tcp/, udp/, handler/ (basic, echo, quote, exec)
├── format/               OutputSink: raw, hex, silent
└── util/
src/main/dist/            files copied as-is to target/dist (jnc.bat, conf/)
```

## History

* `v2.0.0` — rewrite: command line first, optional JSON profile, no global state, no bundled JRE,
  Log4j 2.26 / Jackson 2.23 / Java 21, test suite without sleeps, fixed ports or test ordering.
* `v1.0.0-RC5` and older are kept under the `v1-legacy` tag.

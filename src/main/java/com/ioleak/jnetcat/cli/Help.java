package com.ioleak.jnetcat.cli;

import com.ioleak.jnetcat.util.PortServices;

public final class Help {

  private Help() {}

  public static String usage(String version) {
    return """
        JNetcat %s - network debugging tool (TCP/UDP client and server), Ncat compatible

        Usage:
          jnc [options] [host] [port]     connect as a client (-z: port scan, ranges and lists allowed)
          jnc -U [options] <path>         connect to a Unix domain socket
          jnc -l [options] <port>         listen as a server (with -U: -lU <socket path>)
          jnc --jn-http [options] [port]  serve the current directory over HTTP (static files)
          jnc --jn-curl [options] <url>   issue one HTTP request (curl-like subset)
          jnc --jn-ping [options] <target...>  TCP connect benchmark / watchdog (latency ranking)
          jnc --jn-dns [type] [name|ip...]  DNS query (auto: A+AAAA for names, PTR for IPs; types
                                          A, AAAA, MX, TXT, NS, PTR, SOA, CNAME, ANY, AXFR)
          jnc --jn-dns-servers            print the system DNS servers and search domains
          jnc --jn-hash <algo> [file...]  hash files or stdin (md5, sha1, sha256, sha384, sha512)
          jnc --jn-encode <fmt> [file]    encode base64, base64url or hex (--jn-decode reverses)
          jnc --jn-hexdump [file]         hexdump a file or stdin (ASCII column left, hex right)

        Options (netcat / Ncat compatible):
          -4, --ipv4                  IPv4 addresses only
          -6, --ipv6                  IPv6 addresses only
          -l, --listen                bind and listen for incoming connections
          -U, --unixsock              use a Unix domain socket: the positional argument is the socket path
          -k, --keep-open             listen mode: accept multiple connections concurrently (default: one)
          -m, --max-conns <n>         listen mode: maximum simultaneous connections (requires -k, default 100)
          -u, --udp                   use UDP instead of TCP
          -p, --source-port <port>    source port to use (listen port when -l is used)
          -s, --source <addr>         source address to use (does not affect -l)
          -w, --wait <time>           connect timeout (default 10s, 0 = no timeout)
          -i, --idle-timeout <time>   idle read/write timeout (0 = none)
          -d, --delay <time>          wait between read/writes
          -I, --receive-buffer <n>    TCP receive buffer size in bytes
          -O, --send-buffer <n>       TCP send buffer size in bytes
          -b                          UDP: enable broadcast
          -q <time>                   after EOF on stdin, wait <time> then quit
          -W, --recv-limit <bytes>    TCP client: stop reading after this many bytes
          -N                          accepted for compatibility (shutdown on EOF is the default)
              --no-shutdown           do not close the sending side on EOF of stdin
              --recv-only             only receive data, never send anything
              --send-only             only send data, ignore replies, quit on EOF
          -n, --nodns                 do not resolve hostnames via DNS
          -C, --crlf                  use CRLF for end-of-line sequence
          -e, --exec <command>        run a program connected to the socket
          -c, --sh-exec <command>     run a shell command connected to the socket
              --jn-pty                with -e/-c: run the command on a pseudo-terminal via the OS
                                      script utility (Unix only; interactive prompts and Ctrl+C)
          -o, --output <file>         dump session data (in and out) to a file
          -x, --hex-dump <file>       dump session data (in and out) as hex to a file
              --append-output         append to -o/-x files instead of truncating them
              --allow <list>          listen mode: comma separated allowed hosts/CIDR (* for all)
              --allowfile <file>      listen mode: read allowed hosts from a file (one per line)
              --deny <list>           listen mode: comma separated denied hosts/CIDR
              --denyfile <file>       listen mode: read denied hosts from a file (one per line)
              --ssl                   use TLS (TCP only; other --ssl-* options require --ssl)
              --ssl-cert <pem>        certificate chain in PEM (listen mode; client certificate in client mode)
              --ssl-key <pem>         private key in PKCS#8 PEM
              --ssl-trustfile <pem>   trust file to verify the peer (listen mode: require a client certificate)
              --ssl-verify            verify the peer certificate and host name (default)
              --ssl-noverify          do not verify the peer certificate
              --ssl-ciphers <list>    comma separated TLS cipher suite names (JDK names)
              --ssl-servername <name> SNI server name, also used for host name verification
              --ssl-alpn <list>       comma separated ALPN protocols (e.g. h2,http/1.1)
              --jn-tls-info           with --ssl: log protocol, cipher, ALPN and peer certificate
              --jn-starttls <proto>   client: negotiate STARTTLS before the TLS handshake
                                      (smtp, imap, pop3 or ldap); the --ssl-* options apply
              --proxy <host:port>     connect through an HTTP or SOCKS5 proxy (client and scan modes)
              --proxy-type <type>     proxy type: http (default) or socks5 (socks4 not supported)
              --proxy-auth <user:pass> credentials for --proxy <host:port> or --jn-proxy-server
          -z                          zero-I/O scan: report open ports only (-z --ssl tests the TLS handshake;
                                      --jn-nmap switches to the nmap-style output and target syntax)
          -v, --verbose               increase log verbosity (may be repeated)
          -h, --help                  show this help
              --version               show the version

        JNetcat extensions:
              --jn-format <format>    stdout format: raw | hex | silent (default: raw)
              --jn-handler <kind>     listen handler: basic | echo | quote | shell | http (default: basic)
              --jn-http               serve the current directory over HTTP (-l -k --jn-handler http, default port 8000)
              --jn-root <dir>         with --jn-http / --jn-handler http: directory to serve (default: .)
              --jn-curl               HTTP request mode (curl-like subset): jnc --jn-curl [options] <url>
              --jn-quotes <file>      quotes file for the quote server (default: conf/quotes.txt)
              --jn-bind <address>     address to bind to in listen mode (default: all interfaces)
              --jn-send <file>        client: send a file, print its SHA-256 (TCP only)
              --jn-receive <file>     listen mode: receive a stream into a file + SHA-256 (TCP only)
              --jn-send-dir <dir>     client: send a directory as a tar stream (repeatable, TCP only)
              --jn-receive-dir <dir>  listen mode: extract a received tar archive into <dir>
              --jn-gzip               compress the --jn-send/--jn-send-dir stream with gzip;
                                      on --jn-receive decompress the stream, on --jn-receive-dir
                                      require it (tar/tar.gz are auto-detected otherwise)
              --jn-timestamp          hex output: prefix each chunk with time and delta
              --jn-stdin <mode>       stdin mode: auto (raw bytes when stdin is not a terminal,
                                      lines when it is), lines (UTF-8 + LF, CRLF with -C) or
                                      raw (binary safe chunks, nothing added)
              --jn-nodelay            TCP: disable Nagle (TCP_NODELAY)
              --jn-keepalive          TCP: enable keepalive; --jn-keepalive-idle <time>,
                                      --jn-keepalive-interval <time> and --jn-keepalive-count <n>
                                      override the OS idle, interval and probe count (>= 1s)
              --jn-reuseaddr          listen mode: set SO_REUSEADDR before bind (a restart can
                                      reuse a port in TIME_WAIT; on Windows it lets another
                                      socket bind the same port)
              --jn-retry <n|forever>  client/listen: retry the connect or bind up to <n> attempts
                                      (default 1 = no retry) or forever; after a dropped session
                                      only with -e/-c or --recv-only
              --jn-retry-interval <t> fixed pause between two attempts (default 1s, requires
                                      --jn-retry)
              --jn-scan-threads <n>   scan mode (-z): concurrent connections, 1-1024 (default 16)
              --jn-nmap               nmap-style scan: every argument is a target (host, a,b,
                                      10.0.0.1-20, 10.0.0.0/24); default ports: top 100
              --jn-service            detect services/versions (implies --jn-nmap, TCP only)
              --jn-ports <list>       ports: 22,80,443,1-1024 or service names (ssh,http)
              --jn-top-ports <n>      scan the n most common ports (1-%d, default in nmap mode: 100)
              --jn-scan-profile <p>   timing: T0..T5 or paranoid, sneaky, polite, normal,
                                      aggressive, insane (default T3)
              --jn-target-file <file> nmap mode: read targets from a file (one per line, # comments)
              --jn-exclude <list>     nmap mode: excluded targets (host, range, CIDR, comma list)
              --jn-report <file>      scan: write a report (text, JSON or CSV)
              --jn-report-format <f>  report format: text | json | csv (default: from the extension)
              --jn-reverse-dns        with --jn-nmap / --jn-ping: resolve PTR names
              --jn-ping               TCP connect benchmark: repeat a TCP connect per target
                                      (--jn-ping-count times on one port) and rank by avg latency
              --jn-ping-count <n>     attempts per target, 1-100 (default 5)
              --jn-ping-interval <t>  pause between attempts; watchdog period with --jn-ping-loop
                                      (default 5s in loop mode)
              --jn-ping-top <n>       print only the n fastest targets (the report keeps all)
              --jn-ping-icmp          ICMP echo through the OS ping binary instead of TCP connect
                                      (no port; RTT and TTL come from ping, one process per attempt)
              --jn-ping-icmp-bin <b>  ping executable to run (default: ping on PATH, Windows
                                      falls back to the System32 ping.exe)
              --jn-ping-template <t>  host template with one %%d placeholder, e.g.
                                      nordvpn%%d.nordvpn.com (%%04d zero-pads)
              --jn-ping-range <r>     values for the template: start-end or start-end:step
                                      (e.g. 2000-4000, 2000-4000:10)
              --jn-ping-loop          watchdog: probe the single target forever, one timestamped
                                      UP/DOWN line per cycle on stderr (stdout stays clean)
              --jn-ping-stop-on-up    with --jn-ping-loop: stop at the first successful cycle
              --jn-ping-fail-stop <n> with --jn-ping-loop: stop after n consecutive failed cycles
              --jn-hash <algo>        hash files or stdin: md5, sha1, sha256, sha384, sha512
                                      (prints "<hex>  <name>", sha256sum format; no file = stdin)
              --jn-hash-check <hex>   with --jn-hash: compare the digest (OK/MISMATCH on stderr,
                                      exit code 1 on mismatch; ':' separators and <algo>: accepted)
              --jn-encode <fmt>       encode a file or stdin: base64, base64url or hex
              --jn-decode <fmt>       decode base64, base64url or hex (white space / ':' accepted)
              --jn-hexdump [file]     hexdump a file or stdin: 16 bytes per line, offset, ASCII
                                      column on the left, hex bytes on the right
              --jn-forward <local>=<host>:<port>  TCP relay (repeatable): listen on <local> (port or
                                      addr:port) and forward every client to <host>:<port>; -m, -w, -i,
                                      --allow/--deny and --jn-bind apply (plain TCP). With -u the relay
                                      is UDP: one upstream socket per client, sessions end after -i
              --jn-proxy-server <port> run a SOCKS5 (CONNECT + UDP ASSOCIATE) + HTTP CONNECT proxy
                                      on <port> (multi-client like -k; --proxy-auth requires
                                      authentication; --ssl with --ssl-cert/--ssl-key serves TLS)
              --jn-dns [type]         DNS query mode: query type A, AAAA, MX, TXT, NS, PTR, SOA,
                                      CNAME, ANY or AXFR (comma separated list allowed) for every
                                      positional name; prints one tab-separated line per record
                                      (name ttl class type data). Without a type: IP literals are
                                      looked up with PTR (in-addr.arpa/ip6.arpa) and host names with
                                      A and AAAA (-4/-6 restrict the family); the server used is
                                      reported on stderr
              --jn-dns-server <h[:p]> DNS server for --jn-dns (default: system resolver, port 53);
                                      also used by --jn-reverse-dns in --jn-nmap/--jn-ping
              --jn-dns-servers        print the system resolver configuration (source, servers,
                                      search domains) instead of querying; exit 1 when none is found
          -f, --jn-profile <file>     load defaults from a .properties profile

        Listen mode reads stdin and sends it to connected clients (all of them with -k);
        EOF on stdin half-closes the clients unless --no-shutdown.

        Static web server: jnc --jn-http [port] serves the current directory (GET/HEAD only, index.html
        or a directory listing). Use --jn-root <dir> to serve another directory, --ssl for HTTPS.

        HTTP request (--jn-curl): one request through the JDK HTTP client (HTTP/2 with HTTP/1.1
        fallback), URL as the positional argument (http:// assumed when the scheme is omitted).
          -X, --request <method>  GET (default), HEAD, POST, PUT, DELETE, PATCH or any method token
          --data <text|@file|@->  request body; @file streams a file, @- streams stdin (chunked);
                                  repeatable text values are joined with '&'; a body defaults the
                                  method to POST and the Content-Type to application/x-www-form-urlencoded
          --data-binary <...>     same as --data (binary-safe alias)
          -H, --header 'N: v'     extra request header (repeatable); Host, Connection, Content-Length,
                                  Expect, Upgrade and Transfer-Encoding are managed by the client
          --user <user:pass>      Basic authentication (Authorization header; not with -H Authorization)
          --cookie <n=v[; n=v]>   Cookie header value; @file reads name=value lines (repeatable)
          --cookie-jar <file>     write the cookies received (Set-Cookie) as name=value lines
          -F, --form <n=v|n=@f>   multipart/form-data field or file upload (repeatable, default POST)
          --include               write the status line and response headers before the body
          --head                  send HEAD and print the status line and headers (implies --include)
          --silent                do not print the status line on stderr (errors are still printed)
          -L, --location          follow redirects (301/302: POST becomes GET, 303: GET unless HEAD,
                                  307/308: method and body are kept; Authorization dropped on a new host)
          --max-redirs <n>        redirect limit (0-100, default 10)
          --timeout <time>        total timeout of one request (0 = none)
          -o, --output <file>     write the status/headers (with --include/--head) and the body to a
                                  file (streamed, --append-output appends) instead of stdout
          --insecure              do not verify the TLS certificate (alias of --ssl-noverify)
          --cacert <pem>          trust a PEM certificate file (alias of --ssl-trustfile)
          --proxy <host:port>     HTTP proxy (--proxy-auth user:pass; SOCKS5 is not supported here)
          -w, --wait <time>       connect timeout (default 10s)
        Without --include the response body goes to stdout and the final status line (e.g.
        HTTP/1.1 404 Not Found) goes to stderr. The exit code is 0 when the final status is below
        400 and 1 on 4xx/5xx or on a network/TLS/timeout error.

        Port scan (nmap-style subset): jnc --jn-nmap [options] <target...> runs TCP connect scans on
        virtual threads; port states are open, closed or filtered. --jn-service adds passive banner
        reads, an HTTP/1.0 GET on web ports and a TLS handshake on TLS ports (read-only probes).
        Exportable with --jn-report (text table, JSON or CSV).

        TCP ping benchmark: jnc --jn-ping [options] <target...> connects --jn-ping-count times to
        one port (--jn-ports, default 443) per target and ranks targets by average latency (min,
        avg, median, max, loss). Targets, --jn-target-file, --jn-exclude, --jn-scan-threads,
        --jn-scan-profile, --jn-reverse-dns, --jn-report, -w, -4/-6/-n, -s, -I/-O and --proxy
        apply as in scan mode. --jn-ping-template/--jn-ping-range generate numbered host names.
        --jn-ping-icmp swaps the TCP handshake for an OS ICMP echo (one ping process per attempt,
        no port, no --proxy/-s/-I/-O); TTL is reported when the reply carries one. Plain TCP ping
        only (no -u, --ssl).

        Hashing, encodings and hexdump: jnc --jn-hash sha256 file.bin (or stdin when no file is
        given) prints "<hex>  <name>" (sha256sum format); --jn-hash-check <hex> validates the
        digest, prints OK or MISMATCH on stderr and exits 1 on a mismatch. --jn-encode base64|
        base64url|hex and --jn-decode convert one file or stdin to stdout or -o <file>
        (--append-output appends); decoding accepts white space (wrapped base64) and hex ':'
        separators. --jn-hexdump [file] prints 16-byte lines with an 8-digit offset, the ASCII
        column on the left and the hex bytes on the right
        ("00000000  |hello, world    |  68 65 6C 6C 6F 2C 20 77 6F 72 6C 64") to stdout or -o.
        Local only: all network options (-u, -l, --ssl, --proxy, -e/-c, --jn-* network modes...)
        are rejected. Exit codes: 0 success, 1 error (network, usage, configuration, mismatch).

        Pivoting: jnc --jn-forward 8080=10.0.0.5:80 relays TCP clients to a fixed target (with -u:
        UDP datagrams); jnc --jn-proxy-server 1080 --jn-bind 127.0.0.1 serves SOCKS5 (CONNECT and
        UDP ASSOCIATE) and HTTP CONNECT on one port (--proxy-auth user:pass enables authentication,
        --ssl encrypts the listener); --proxy <host:port> tunnels a client or scan connection
        through an HTTP CONNECT or SOCKS5 proxy (with --proxy-type socks5).

        Unix domain sockets (-U/--unixsock): jnc -U /tmp/app.sock (client) or jnc -lU /tmp/app.sock
        (server, -k and -m supported); the socket file is removed when the server stops.

        STARTTLS (--jn-starttls smtp|imap|pop3|ldap): the client negotiates the plaintext upgrade
        (EHLO+STARTTLS, a001 STARTTLS, STLS or the LDAP StartTLS extended request) and then runs
        the TLS handshake with the usual --ssl-* options; --ssl itself is implied.

        DNS (--jn-dns [type] [name|ip...]): UDP query (TCP retry when truncated), one tab-separated
        line per record; --jn-dns-server defaults to the system resolver. Without a type, an IP
        literal is queried with PTR (automatic in-addr.arpa/ip6.arpa conversion) and a host name
        with A and AAAA (-4/-6 restrict the family); the server used is printed on stderr. AXFR
        uses TCP and prints every record of the zone transfer. -o writes the lines to a file.
        --jn-dns-servers prints the resolver configuration instead of querying.

        File and directory transfer: jnc -l --jn-receive report.bin 9001 receives a file and
        jnc --jn-send report.bin host 9001 sends it (SHA-256 of the stream printed on both sides).
        --jn-send-dir/--jn-receive-dir stream a directory as a tar archive (symlinks and special
        files are skipped; the archive root is the directory name). --jn-gzip compresses the
        stream on the sending side and decompresses it on the receiving side; the receiver of a
        directory detects tar and tar.gz automatically, a single file needs --jn-gzip on the
        receiving side to be decompressed.

        Time values are in seconds; append ms, s, m or h (e.g. 500ms, 2m).
        Options may be grouped (-zv) and values attached (-w5, -p8080, --wait=5).
        Precedence: built-in defaults < profile file < command line.

        Not supported: -t/--telnet, --sctp, source routing (-g/-G), -M (TTL), -T (TOS);
        SOCKS4 proxies, HTTP proxy non-CONNECT requests, reverse tunnels, TLS on forward legs;
        --jn-retry with UDP clients or transfers (--jn-send/--jn-receive) and --jn-nodelay or
        --jn-keepalive over UDP or Unix sockets; stdin lines are only used for terminals and
        -C/--crlf (redirected stdin is forwarded as raw bytes);
        nmap SYN/FIN/Xmas/NULL scans, OS detection, NSE scripts and raw sockets. In HTTP request
        mode (--jn-curl): -4/-6, -n, -s/-p source binding, SOCKS5 proxies, gzip decoding
        (Accept-Encoding: identity is sent) and the Ncat options not listed above. Unix sockets
        (-U) do not support --ssl, --proxy, -e/-c, --allow/--deny, -s/-p, -4/-6, -i or the http
        handler.
        Note: -m is --max-conns as in Ncat (not the OpenBSD minttl option).

        Exit codes: 0 success, 1 error (network, usage or configuration, scan with no open port,
        DNS query error, --jn-pty failure, HTTP request mode with a 4xx/5xx final status, ping
        with no reachable target, filter hash mismatch).
        """
        .formatted(version, PortServices.size());
  }
}

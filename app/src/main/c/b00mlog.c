// B00M root activity log helper. Runs as root, subscribes to one NFLOG group and prints
// "<uid> <hex packet head>\n" for every packet the root firewall rejects. Exits when its reader
// goes away (write fails), so it never outlives the app.
//
// Build: NDK clang, see app/build.gradle.kts (task buildB00mLog). No libraries beyond libc.
#include <errno.h>
#include <poll.h>
#include <linux/netfilter/nfnetlink.h>
#include <linux/netfilter/nfnetlink_log.h>
#include <linux/netlink.h>
#include <arpa/inet.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

#define COPY_RANGE 320 // IP + transport headers + a DNS question.

static int send_cfg(int fd, unsigned group, unsigned char family, void *attr, int attr_len, int attr_type) {
    char buf[256];
    memset(buf, 0, sizeof buf);
    struct nlmsghdr *nh = (struct nlmsghdr *)buf;
    nh->nlmsg_type = (NFNL_SUBSYS_ULOG << 8) | NFULNL_MSG_CONFIG;
    nh->nlmsg_flags = NLM_F_REQUEST | NLM_F_ACK;
    struct nfgenmsg *g = (struct nfgenmsg *)NLMSG_DATA(nh);
    g->nfgen_family = family;
    g->version = NFNETLINK_V0;
    g->res_id = htons(group);
    struct nlattr *a = (struct nlattr *)((char *)g + NLMSG_ALIGN(sizeof *g));
    a->nla_type = attr_type;
    a->nla_len = NLA_HDRLEN + attr_len;
    memcpy((char *)a + NLA_HDRLEN, attr, attr_len);
    nh->nlmsg_len = NLMSG_LENGTH(NLMSG_ALIGN(sizeof *g) + NLA_ALIGN(a->nla_len));
    struct sockaddr_nl to = {.nl_family = AF_NETLINK};
    if (sendto(fd, buf, nh->nlmsg_len, 0, (struct sockaddr *)&to, sizeof to) < 0) return -1;
    struct pollfd ack = {.fd = fd, .events = POLLIN};
    while (poll(&ack, 1, 2000) > 0) {
        ssize_t n = recv(fd, buf, sizeof buf, 0);
        if (n < 0) return -1;
        if (nh->nlmsg_type != NLMSG_ERROR || n < NLMSG_LENGTH(sizeof(struct nlmsgerr))) continue;
        int error = ((struct nlmsgerr *)NLMSG_DATA(nh))->error;
        if (!error) return 0;
        errno = -error;
        return -1;
    }
    errno = ETIMEDOUT;
    return -1;
}

int main(int argc, char **argv) {
    unsigned group = argc > 1 ? (unsigned)atoi(argv[1]) : 47;
    signal(SIGPIPE, SIG_DFL);
    setvbuf(stdout, NULL, _IOLBF, 0);

    int fd = socket(AF_NETLINK, SOCK_RAW, NETLINK_NETFILTER);
    if (fd < 0) { perror("socket"); return 1; }
    struct sockaddr_nl me = {.nl_family = AF_NETLINK};
    if (bind(fd, (struct sockaddr *)&me, sizeof me) < 0) { perror("bind"); return 1; }
    int rcv = 1 << 20;
    setsockopt(fd, SOL_SOCKET, SO_RCVBUF, &rcv, sizeof rcv);

    struct nfulnl_msg_config_cmd bind_cmd = {.command = NFULNL_CFG_CMD_BIND};
    if (send_cfg(fd, group, AF_UNSPEC, &bind_cmd, sizeof bind_cmd, NFULA_CFG_CMD) < 0) { perror("bind group"); return 1; }
    struct nfulnl_msg_config_mode mode = {.copy_range = htonl(COPY_RANGE), .copy_mode = NFULNL_COPY_PACKET};
    if (send_cfg(fd, group, AF_UNSPEC, &mode, sizeof mode, NFULA_CFG_MODE) < 0) { perror("copy mode"); return 1; }
    // NFULA_UID comes with every locally generated packet; no flag needed.
    printf("ready\n");

    static char buf[1 << 16];
    static char line[16 + COPY_RANGE * 2 + 2];
    static const char hex[] = "0123456789abcdef";
    struct pollfd fds[] = {{.fd = fd, .events = POLLIN}, {.fd = STDOUT_FILENO}};
    for (;;) {
        if (poll(fds, 2, -1) < 0) {
            if (errno == EINTR) continue;
            return 1;
        }
        if (fds[1].revents) return 0; // Reader closed, even when no packets arrive.
        ssize_t n = recv(fd, buf, sizeof buf, 0);
        if (n < 0) {
            if (errno == EINTR || errno == ENOBUFS) continue; // ENOBUFS: burst dropped, keep going.
            perror("recv");
            return 1;
        }
        for (struct nlmsghdr *nh = (struct nlmsghdr *)buf; NLMSG_OK(nh, (unsigned)n); nh = NLMSG_NEXT(nh, n)) {
            if ((nh->nlmsg_type & 0xff) != NFULNL_MSG_PACKET) continue;
            struct nfgenmsg *g = (struct nfgenmsg *)NLMSG_DATA(nh);
            int len = nh->nlmsg_len - NLMSG_LENGTH(sizeof *g);
            struct nlattr *a = (struct nlattr *)((char *)g + NLMSG_ALIGN(sizeof *g));
            long uid = -1;
            unsigned char *payload = NULL;
            int plen = 0;
            while (len >= (int)NLA_HDRLEN && a->nla_len >= NLA_HDRLEN && a->nla_len <= len) {
                int type = a->nla_type & NLA_TYPE_MASK;
                void *data = (char *)a + NLA_HDRLEN;
                if (type == NFULA_UID) uid = ntohl(*(unsigned *)data);
                else if (type == NFULA_PAYLOAD) { payload = data; plen = a->nla_len - NLA_HDRLEN; }
                len -= NLA_ALIGN(a->nla_len);
                a = (struct nlattr *)((char *)a + NLA_ALIGN(a->nla_len));
            }
            if (!payload || uid < 0) continue;
            if (plen > COPY_RANGE) plen = COPY_RANGE;
            int p = snprintf(line, sizeof line, "%ld ", uid);
            for (int i = 0; i < plen; i++) { line[p++] = hex[payload[i] >> 4]; line[p++] = hex[payload[i] & 15]; }
            line[p++] = '\n';
            if (write(STDOUT_FILENO, line, p) < 0) return 0; // Reader gone.
        }
    }
}

/*
 * hollow_ns.c — Native Linux mount-namespace, /proc scanner, statvfs, and Portal bind-mount engine.
 *
 * Replaces hundreds of shell forks (nsenter, awk, grep, stat, df, mount, umount) with direct
 * kernel syscalls (setns, mount, umount2, statvfs, lsetxattr, opendir/readlink).
 */

#define _GNU_SOURCE
#include "hollow_dm.h"

#include <ctype.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <linux/fs.h>
#include <sched.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mount.h>
#include <sys/stat.h>
#include <sys/statvfs.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <sys/xattr.h>
#include <unistd.h>

#define MAX_SEEN_NS 512
#define MAX_NS_LEN 64
#define MAX_PROC_LINE 4096

static const char *SELINUX_MEDIA_RW_CTX = "u:object_r:media_rw_data_file:s0";

static const char *PORTAL_RUNTIME_BASES[] = {
    "/mnt/pass_through/0/emulated",
    "/mnt/runtime/default/emulated",
    "/mnt/runtime/read/emulated",
    "/mnt/runtime/write/emulated",
    "/mnt/runtime/full/emulated",
    "/mnt/androidwritable/0/emulated",
    "/mnt/installer/0/emulated"
};
#define NUM_PORTAL_BASES ((int)(sizeof(PORTAL_RUNTIME_BASES) / sizeof(PORTAL_RUNTIME_BASES[0])))

static const char *PORTAL_UNMOUNT_BASES[] = {
    "/data/media/0",
    "/mnt/pass_through/0/emulated/0",
    "/mnt/runtime/default/emulated/0",
    "/mnt/runtime/read/emulated/0",
    "/mnt/runtime/write/emulated/0",
    "/mnt/runtime/full/emulated/0",
    "/mnt/androidwritable/0/emulated/0",
    "/mnt/installer/0/emulated/0",
    "/storage/emulated/0"
};
#define NUM_PORTAL_UNMOUNT_BASES ((int)(sizeof(PORTAL_UNMOUNT_BASES) / sizeof(PORTAL_UNMOUNT_BASES[0])))

typedef struct {
    char items[MAX_SEEN_NS][MAX_NS_LEN];
    int count;
} NsSet;

static int ns_set_contains(const NsSet *set, const char *ns) {
    if (!ns || !ns[0]) return 0;
    for (int i = 0; i < set->count; i++) {
        if (strcmp(set->items[i], ns) == 0) return 1;
    }
    return 0;
}

static void ns_set_add(NsSet *set, const char *ns) {
    if (!ns || !ns[0] || set->count >= MAX_SEEN_NS) return;
    if (ns_set_contains(set, ns)) return;
    snprintf(set->items[set->count], MAX_NS_LEN, "%s", ns);
    set->count++;
}

static int read_proc_ns(pid_t pid, char *out, size_t out_size) {
    char p[64];
    snprintf(p, sizeof(p), "/proc/%d/ns/mnt", (int)pid);
    ssize_t n = readlink(p, out, out_size - 1);
    if (n <= 0) {
        out[0] = '\0';
        return -1;
    }
    out[n] = '\0';
    return 0;
}

static int is_numeric_str(const char *s) {
    if (!s || !s[0]) return 0;
    for (const char *p = s; *p; p++) {
        if (*p < '0' || *p > '9') return 0;
    }
    return 1;
}

static int wait_child_status(pid_t pid) {
    int status = 0;
    while (waitpid(pid, &status, 0) < 0) {
        if (errno == EINTR) continue;
        return -1;
    }
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    return -1;
}

static void unescape_proc_field(char *dst, const char *src, size_t cap) {
    size_t j = 0;
    for (size_t i = 0; src[i] != '\0' && j + 1 < cap; i++) {
        if (src[i] == '\\' &&
            src[i + 1] >= '0' && src[i + 1] <= '7' &&
            src[i + 2] >= '0' && src[i + 2] <= '7' &&
            src[i + 3] >= '0' && src[i + 3] <= '7') {
            int val = ((src[i + 1] - '0') << 6) |
                      ((src[i + 2] - '0') << 3) |
                      (src[i + 3] - '0');
            dst[j++] = (char)val;
            i += 3;
        } else {
            dst[j++] = src[i];
        }
    }
    dst[j] = '\0';
}

static int mkdir_p(const char *path, mode_t mode) {
    char tmp[PATH_MAX];
    size_t len = strlen(path);
    if (len == 0 || len >= sizeof(tmp)) return -1;
    memcpy(tmp, path, len + 1);
    for (char *p = tmp + 1; *p; p++) {
        if (*p == '/') {
            *p = '\0';
            (void)mkdir(tmp, mode);
            *p = '/';
        }
    }
    if (mkdir(tmp, mode) < 0 && errno != EEXIST) {
        struct stat st;
        if (stat(tmp, &st) == 0 && S_ISDIR(st.st_mode)) return 0;
        return -1;
    }
    return 0;
}

static void clear_immutable_flag(const char *path) {
    int fd = open(path, O_RDONLY | O_NONBLOCK | O_CLOEXEC);
    if (fd < 0) return;
    int flags = 0;
    if (ioctl(fd, FS_IOC_GETFLAGS, &flags) == 0 && (flags & FS_IMMUTABLE_FL)) {
        flags &= ~FS_IMMUTABLE_FL;
        (void)ioctl(fd, FS_IOC_SETFLAGS, &flags);
    }
    close(fd);
}

static void set_selinux_ctx(const char *path, const char *ctx) {
    if (!path || !ctx) return;
    (void)lsetxattr(path, "security.selinux", ctx, strlen(ctx) + 1, 0);
}

static int enter_pid_mnt_ns(pid_t pid) {
    char ns_path[64];
    snprintf(ns_path, sizeof(ns_path), "/proc/%d/ns/mnt", (int)pid);
    int fd = open(ns_path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return -1;
    int rc = setns(fd, CLONE_NEWNS);
    int saved = errno;
    close(fd);
    errno = saved;
    return rc;
}

static int proc_mounts_has(pid_t pid, const char *mnt, int *has_discard_out) {
    char path[64];
    snprintf(path, sizeof(path), "/proc/%d/mounts", (int)pid);
    FILE *f = fopen(path, "r");
    if (!f) return 0;

    char line[MAX_PROC_LINE];
    char mp[PATH_MAX];
    int found = 0;
    if (has_discard_out) *has_discard_out = 0;

    while (fgets(line, sizeof(line), f)) {
        char *sp1 = strchr(line, ' ');
        if (!sp1) continue;
        char *mp_start = sp1 + 1;
        char *sp2 = strchr(mp_start, ' ');
        if (!sp2) continue;
        *sp2 = '\0';
        unescape_proc_field(mp, mp_start, sizeof(mp));
        if (strcmp(mp, mnt) == 0) {
            found = 1;
            if (has_discard_out) {
                char *fs_start = sp2 + 1;
                char *sp3 = strchr(fs_start, ' ');
                if (sp3) {
                    char *opts_start = sp3 + 1;
                    char *sp4 = strchr(opts_start, ' ');
                    if (sp4) *sp4 = '\0';
                    if (strstr(opts_start, "discard") != NULL) {
                        *has_discard_out = 1;
                    }
                }
            }
            break;
        }
    }
    fclose(f);
    return found;
}

static int read_proc_cmdline_arg0(pid_t pid, char *out, size_t cap) {
    char path[64];
    snprintf(path, sizeof(path), "/proc/%d/cmdline", (int)pid);
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) {
        out[0] = '\0';
        return -1;
    }
    ssize_t n = read(fd, out, cap - 1);
    close(fd);
    if (n <= 0) {
        out[0] = '\0';
        return -1;
    }
    out[n] = '\0';
    return 0;
}

static uint64_t get_img_phys_bytes(const char *img_path) {
    if (!img_path || !img_path[0]) return 0;
    struct stat st;
    if (stat(img_path, &st) == 0) {
        return (uint64_t)st.st_blocks * 512ULL;
    }
    return 0;
}

static uint64_t get_statvfs_used_bytes_direct(const char *mnt) {
    struct statvfs sv;
    if (statvfs(mnt, &sv) != 0) return 0;
    uint64_t bsize = sv.f_frsize ? (uint64_t)sv.f_frsize : (uint64_t)sv.f_bsize;
    if (bsize == 0) return 0;
    uint64_t used_blocks = (sv.f_blocks >= sv.f_bfree) ? (uint64_t)(sv.f_blocks - sv.f_bfree) : 0ULL;
    return used_blocks * bsize;
}

static uint64_t get_statvfs_used_bytes_in_pid(pid_t pid, const char *mnt) {
    int pfd[2];
    if (pipe(pfd) != 0) {
        return get_statvfs_used_bytes_direct(mnt);
    }
    pid_t child = fork();
    if (child == 0) {
        close(pfd[0]);
        uint64_t used = 0;
        if (pid <= 0 || pid == getpid() || enter_pid_mnt_ns(pid) == 0) {
            used = get_statvfs_used_bytes_direct(mnt);
        }
        ssize_t unused = write(pfd[1], &used, sizeof(used));
        (void)unused;
        close(pfd[1]);
        _exit(0);
    }
    close(pfd[1]);
    uint64_t used = 0;
    if (child > 0) {
        ssize_t n = read(pfd[0], &used, sizeof(used));
        if (n != (ssize_t)sizeof(used)) used = 0;
        (void)wait_child_status(child);
    }
    close(pfd[0]);
    return used;
}

static int stat_dev_ino_in_pid(pid_t pid, const char *path, uint64_t *dev_out, uint64_t *ino_out) {
    typedef struct {
        int ok;
        uint64_t dev;
        uint64_t ino;
    } StatReply;

    int pfd[2];
    if (pipe(pfd) != 0) return -1;
    pid_t child = fork();
    if (child == 0) {
        close(pfd[0]);
        StatReply rep = {0, 0, 0};
        if (pid <= 0 || pid == getpid() || enter_pid_mnt_ns(pid) == 0) {
            struct stat st;
            if (stat(path, &st) == 0) {
                rep.ok = 1;
                rep.dev = (uint64_t)st.st_dev;
                rep.ino = (uint64_t)st.st_ino;
            }
        }
        ssize_t unused = write(pfd[1], &rep, sizeof(rep));
        (void)unused;
        close(pfd[1]);
        _exit(0);
    }
    close(pfd[1]);
    StatReply rep = {0, 0, 0};
    if (child > 0) {
        ssize_t n = read(pfd[0], &rep, sizeof(rep));
        if (n != (ssize_t)sizeof(rep)) rep.ok = 0;
        (void)wait_child_status(child);
    }
    close(pfd[0]);
    if (!rep.ok) return -1;
    if (dev_out) *dev_out = rep.dev;
    if (ino_out) *ino_out = rep.ino;
    return 0;
}

static int mount_ext4_in_pid(pid_t pid, const char *dm_dev, const char *mnt, int use_discard) {
    pid_t child = fork();
    if (child < 0) return -1;
    if (child == 0) {
        if (pid > 0 && pid != getpid()) {
            if (enter_pid_mnt_ns(pid) != 0) {
                _exit(10);
            }
        }
        if (proc_mounts_has(getpid(), mnt, NULL)) {
            _exit(0);
        }
        if (mount(dm_dev, mnt, "ext4", MS_NOATIME, use_discard ? "discard" : NULL) == 0) {
            _exit(0);
        }
        if (use_discard && mount(dm_dev, mnt, "ext4", MS_NOATIME, NULL) == 0) {
            _exit(2);
        }
        fprintf(stderr, "hollow_ns: mount(%s -> %s) in pid %d failed: %s\n",
                dm_dev, mnt, (int)pid, strerror(errno));
        _exit(1);
    }
    return wait_child_status(child);
}

static void prepare_mounted_vault_root_in_pid(pid_t pid, const char *mnt, const char *marker) {
    pid_t child = fork();
    if (child != 0) {
        if (child > 0) (void)wait_child_status(child);
        return;
    }
    if (pid > 0 && pid != getpid() && enter_pid_mnt_ns(pid) != 0) {
        _exit(0);
    }
    char marker_path[PATH_MAX];
    snprintf(marker_path, sizeof(marker_path), "%s/%s", mnt, marker);
    int mfd = open(marker_path, O_WRONLY | O_CREAT | O_CLOEXEC, 0644);
    if (mfd >= 0) close(mfd);
    (void)chmod(marker_path, 0644);
    (void)chown(mnt, 1023, 1023);
    (void)chmod(mnt, 0711);
    set_selinux_ctx(mnt, SELINUX_MEDIA_RW_CTX);
    set_selinux_ctx(marker_path, SELINUX_MEDIA_RW_CTX);
    _exit(0);
}

static int is_zygote_or_daemon_cmd(const char *cmd) {
    if (!cmd || !cmd[0]) return 0;
    const char *names[] = {
        "zygote64", "zygote", "usap64", "usap32", "webview_zygote",
        "com.android.providers.media.module",
        "com.google.android.providers.media.module",
        "android.process.media",
        "vold"
    };
    for (size_t i = 0; i < sizeof(names) / sizeof(names[0]); i++) {
        if (strcmp(cmd, names[i]) == 0) return 1;
    }
    return 0;
}

static int is_mediaprovider_cmd(const char *cmd) {
    if (!cmd || !cmd[0]) return 0;
    return strcmp(cmd, "com.android.providers.media.module") == 0 ||
           strcmp(cmd, "com.google.android.providers.media.module") == 0 ||
           strcmp(cmd, "android.process.media") == 0;
}

static int is_in_pkg_list(const char *cmd, int pkg_count, char **pkgs) {
    if (!cmd || !cmd[0] || pkg_count <= 0) return 0;
    for (int i = 0; i < pkg_count; i++) {
        const char *pkg = pkgs[i];
        size_t plen = strlen(pkg);
        if (strncmp(cmd, pkg, plen) == 0 && (cmd[plen] == '\0' || cmd[plen] == ':')) {
            return 1;
        }
    }
    return 0;
}

/*
 * Subcommand: statvfs <my_pid> <mnt> [<img_path>]
 * Prints: PHYS=<bytes> FILES=<bytes>
 */
static int cmd_statvfs(int argc, char **argv) {
    if (argc < 4) {
        fprintf(stderr, "usage: hollow_dm statvfs <my_pid> <mnt> [img_path]\n");
        return 2;
    }
    pid_t my_pid = (pid_t)atoi(argv[2]);
    const char *mnt = argv[3];
    const char *img_path = (argc >= 5) ? argv[4] : "";

    uint64_t phys = get_img_phys_bytes(img_path);
    uint64_t files = get_statvfs_used_bytes_in_pid(my_pid, mnt);
    printf("PHYS=%llu FILES=%llu ENGINE=NATIVE\n", (unsigned long long)phys, (unsigned long long)files);
    return 0;
}

/*
 * Subcommand: ns-mount-ext4 <my_pid> <dm_dev> <mnt> <marker> <img_path> [pkg1 pkg2 ...]
 */
static int cmd_ns_mount_ext4(int argc, char **argv) {
    if (argc < 7) {
        fprintf(stderr, "usage: hollow_dm ns-mount-ext4 <my_pid> <dm_dev> <mnt> <marker> <img_path> [pkgs...]\n");
        return 2;
    }
    pid_t my_pid = (pid_t)atoi(argv[2]);
    const char *dm_dev = argv[3];
    const char *mnt = argv[4];
    const char *marker = argv[5];
    const char *img_path = argv[6];
    int pkg_count = argc - 7;
    char **pkgs = (pkg_count > 0) ? &argv[7] : NULL;

    clear_immutable_flag(mnt);
    (void)mkdir_p(mnt, 0711);
    (void)chmod(mnt, 0711);

    int discard_flag = 1;
    int already_pid1 = proc_mounts_has(1, mnt, &discard_flag);
    if (!already_pid1) {
        int mrc = mount_ext4_in_pid(1, dm_dev, mnt, 1);
        if (mrc == 2) {
            discard_flag = 0;
        } else if (mrc == 0) {
            discard_flag = 1;
        }
    }

    NsSet seen;
    seen.count = 0;
    char ns1[MAX_NS_LEN];
    if (read_proc_ns(1, ns1, sizeof(ns1)) == 0) {
        ns_set_add(&seen, ns1);
    }

    /* Single /proc scan for zygotes, daemons, and isolated packages */
    DIR *dir = opendir("/proc");
    if (dir) {
        struct dirent *ent;
        while ((ent = readdir(dir)) != NULL) {
            if (!is_numeric_str(ent->d_name)) continue;
            pid_t p = (pid_t)atoi(ent->d_name);
            if (p <= 1) continue;

            if (p != my_pid) {
                char cmd[256];
                if (read_proc_cmdline_arg0(p, cmd, sizeof(cmd)) != 0) continue;
                if (!is_zygote_or_daemon_cmd(cmd) && !is_in_pkg_list(cmd, pkg_count, pkgs)) {
                    continue;
                }
            }

            if (proc_mounts_has(p, mnt, NULL)) continue;

            char ns[MAX_NS_LEN];
            if (read_proc_ns(p, ns, sizeof(ns)) == 0) {
                if (ns_set_contains(&seen, ns)) continue;
                ns_set_add(&seen, ns);
            }
            (void)mount_ext4_in_pid(p, dm_dev, mnt, discard_flag);
        }
        closedir(dir);
    }

    /* Ensure manager PID itself has the mount */
    if (!proc_mounts_has(my_pid, mnt, NULL)) {
        int rc = mount_ext4_in_pid(my_pid, dm_dev, mnt, discard_flag);
        if (rc != 0 && rc != 2) {
            return 14;
        }
    }
    if (!proc_mounts_has(my_pid, mnt, NULL)) {
        fprintf(stderr, "hollow_ns: mount verification failed in pid %d\n", (int)my_pid);
        return 14;
    }

    prepare_mounted_vault_root_in_pid(my_pid, mnt, marker);
    uint64_t phys = get_img_phys_bytes(img_path);
    uint64_t files = get_statvfs_used_bytes_in_pid(my_pid, mnt);
    printf("MOUNTED_OK:%s PHYS=%llu FILES=%llu ENGINE=NATIVE\n",
           dm_dev, (unsigned long long)phys, (unsigned long long)files);
    return 0;
}

static int path_is_inside(const char *path, const char *root) {
    size_t rlen = strlen(root);
    if (strncmp(path, root, rlen) != 0) return 0;
    return path[rlen] == '\0' || path[rlen] == '/';
}

static void kill_pids_holding_mnt(const char *mnt, pid_t self_ignore_pid) {
    DIR *proc = opendir("/proc");
    if (!proc) return;
    pid_t my_pid = getpid();
    pid_t ppid = getppid();
    struct dirent *ent;
    while ((ent = readdir(proc)) != NULL) {
        if (!is_numeric_str(ent->d_name)) continue;
        pid_t p = (pid_t)atoi(ent->d_name);
        if (p <= 1 || p == my_pid || p == ppid || p == self_ignore_pid) continue;

        char fd_dir_path[64];
        snprintf(fd_dir_path, sizeof(fd_dir_path), "/proc/%d/fd", (int)p);
        DIR *fdd = opendir(fd_dir_path);
        if (!fdd) continue;
        int holding = 0;
        struct dirent *fent;
        while ((fent = readdir(fdd)) != NULL) {
            if (!is_numeric_str(fent->d_name)) continue;
            char link_p[128], target[PATH_MAX];
            snprintf(link_p, sizeof(link_p), "/proc/%d/fd/%s", (int)p, fent->d_name);
            ssize_t n = readlink(link_p, target, sizeof(target) - 1);
            if (n > 0) {
                target[n] = '\0';
                if (path_is_inside(target, mnt)) {
                    holding = 1;
                    break;
                }
            }
        }
        closedir(fdd);
        if (holding) {
            (void)kill(p, SIGKILL);
        }
    }
    closedir(proc);
}

static int umount_in_pid(pid_t pid, const char *mnt, int allow_lazy) {
    pid_t child = fork();
    if (child < 0) return -1;
    if (child == 0) {
        if (pid > 0 && pid != getpid() && enter_pid_mnt_ns(pid) != 0) {
            _exit(1);
        }
        if (umount2(mnt, 0) == 0) _exit(0);
        if (errno == EINVAL || errno == ENOENT) _exit(0);
        if (allow_lazy && umount2(mnt, MNT_DETACH) == 0) _exit(0);
        _exit(1);
    }
    return wait_child_status(child);
}

/*
 * Subcommand: ns-umount-all <mnt> [<my_pid>]
 */
static int cmd_ns_umount_all(int argc, char **argv) {
    if (argc < 3) {
        fprintf(stderr, "usage: hollow_dm ns-umount-all <mnt> [my_pid]\n");
        return 2;
    }
    const char *mnt = argv[2];
    pid_t my_pid = (argc >= 4) ? (pid_t)atoi(argv[3]) : -1;

    int any_mounted = 0;
    DIR *dir = opendir("/proc");
    if (dir) {
        struct dirent *ent;
        while ((ent = readdir(dir)) != NULL) {
            if (!is_numeric_str(ent->d_name)) continue;
            pid_t p = (pid_t)atoi(ent->d_name);
            if (proc_mounts_has(p, mnt, NULL)) {
                any_mounted = 1;
                break;
            }
        }
        closedir(dir);
    }
    if (!any_mounted) {
        printf("UNMOUNT_OK ENGINE=NATIVE\n");
        return 0;
    }

    /* Flush & fstrim inside PID 1 best-effort */
    if (proc_mounts_has(1, mnt, NULL)) {
        pid_t child = fork();
        if (child == 0) {
            if (enter_pid_mnt_ns(1) == 0) {
                sync();
                int fd = open(mnt, O_RDONLY | O_CLOEXEC);
                if (fd >= 0) {
                    struct fstrim_range range;
                    memset(&range, 0, sizeof(range));
                    range.len = ULLONG_MAX;
                    (void)ioctl(fd, FITRIM, &range);
                    close(fd);
                }
            }
            _exit(0);
        }
        if (child > 0) (void)wait_child_status(child);
    }
    sync();

    if (proc_mounts_has(1, mnt, NULL)) {
        if (umount_in_pid(1, mnt, 0) != 0) {
            kill_pids_holding_mnt(mnt, my_pid);
            (void)umount_in_pid(1, mnt, 1);
        }
    }

    NsSet seen;
    seen.count = 0;
    char ns1[MAX_NS_LEN];
    if (read_proc_ns(1, ns1, sizeof(ns1)) == 0) {
        ns_set_add(&seen, ns1);
    }

    dir = opendir("/proc");
    if (dir) {
        struct dirent *ent;
        while ((ent = readdir(dir)) != NULL) {
            if (!is_numeric_str(ent->d_name)) continue;
            pid_t p = (pid_t)atoi(ent->d_name);
            if (!proc_mounts_has(p, mnt, NULL)) continue;
            char ns[MAX_NS_LEN];
            if (read_proc_ns(p, ns, sizeof(ns)) == 0) {
                if (ns_set_contains(&seen, ns)) continue;
                ns_set_add(&seen, ns);
            }
            (void)umount_in_pid(p, mnt, 1);
        }
        closedir(dir);
    }

    (void)umount2(mnt, 0);
    printf("UNMOUNT_OK ENGINE=NATIVE\n");
    return 0;
}

/*
 * Subcommand: vault-probe <dm_name> <img_path> <hdr_path> <mnt> <my_pid>
 * Replaces refreshState()'s shell probe with ~1-2ms C syscalls & self-healing.
 */
static int cmd_vault_probe(int argc, char **argv) {
    if (argc < 7) {
        fprintf(stderr, "usage: hollow_dm vault-probe <dm_name> <img_path> <hdr_path> <mnt> <my_pid>\n");
        return 2;
    }
    const char *dm_name = argv[2];
    const char *img_path = argv[3];
    const char *hdr_path = argv[4];
    const char *mnt = argv[5];
    pid_t my_pid = (pid_t)atoi(argv[6]);

    struct stat st;
    int has_img = (stat(img_path, &st) == 0 && S_ISREG(st.st_mode)) ? 1 : 0;
    uint64_t phys = has_img ? ((uint64_t)st.st_blocks * 512ULL) : 0ULL;
    int has_hdr = (stat(hdr_path, &st) == 0 && S_ISREG(st.st_mode)) ? 1 : 0;
    int is_mnt_self = proc_mounts_has(my_pid, mnt, NULL);

    if (!is_mnt_self) {
        char dm_dev[64] = {0};
        int use_discard = 0;
        if (dm_get_status_dev(dm_name, dm_dev, sizeof(dm_dev)) == 0 &&
            proc_mounts_has(1, mnt, &use_discard)) {
            NsSet seen;
            seen.count = 0;

            if (my_pid > 1) {
                char ns[MAX_NS_LEN];
                if (read_proc_ns(my_pid, ns, sizeof(ns)) == 0) ns_set_add(&seen, ns);
                (void)mount_ext4_in_pid(my_pid, dm_dev, mnt, use_discard);
            }
            DIR *dir = opendir("/proc");
            if (dir) {
                struct dirent *ent;
                while ((ent = readdir(dir)) != NULL) {
                    if (!is_numeric_str(ent->d_name)) continue;
                    pid_t p = (pid_t)atoi(ent->d_name);
                    if (p <= 1) continue;
                    char cmd[256];
                    if (read_proc_cmdline_arg0(p, cmd, sizeof(cmd)) != 0) continue;
                    if (!is_zygote_or_daemon_cmd(cmd)) continue;
                    if (proc_mounts_has(p, mnt, NULL)) continue;
                    char ns[MAX_NS_LEN];
                    if (read_proc_ns(p, ns, sizeof(ns)) == 0) {
                        if (ns_set_contains(&seen, ns)) continue;
                        ns_set_add(&seen, ns);
                    }
                    (void)mount_ext4_in_pid(p, dm_dev, mnt, use_discard);
                }
                closedir(dir);
            }
            is_mnt_self = proc_mounts_has(my_pid, mnt, NULL);
        }
    }

    uint64_t files = is_mnt_self ? get_statvfs_used_bytes_in_pid(my_pid, mnt) : 0ULL;
    printf("IMG=%d HDR=%d MNT=%d PHYS=%llu FILES=%llu ENGINE=NATIVE\n",
           has_img, has_hdr, is_mnt_self, (unsigned long long)phys, (unsigned long long)files);
    return 0;
}

typedef struct {
    int has_media;
    int isolated;
    int nonfuse;
    int vault_mnt;
    int dst_ok;
    int phone_ok;
    int fuse_b[NUM_PORTAL_BASES];
    int bound_b[NUM_PORTAL_BASES];
} PidMountInfoSummary;

static void inspect_mountinfo_c(
    pid_t pid,
    const char *vault,
    const char *dst_media,
    const char *phone_dst,
    const char *rel,
    const char *portal_needle,
    const int host_base_exists[NUM_PORTAL_BASES],
    PidMountInfoSummary *out
) {
    memset(out, 0, sizeof(*out));
    char path[64];
    snprintf(path, sizeof(path), "/proc/%d/mountinfo", (int)pid);
    FILE *f = fopen(path, "r");
    if (!f) return;

    char line[MAX_PROC_LINE];
    char rt[PATH_MAX];
    char mp[PATH_MAX];
    char base_target[PATH_MAX];

    while (fgets(line, sizeof(line), f)) {
        /* Tokenize by space: id(0) parent(1) dev(2) root(3) mp(4) opts(5) ... "-" fs(after) */
        char *p = line;
        char *fields[8];
        int fi = 0;
        char *fs = NULL;

        while (*p && fi < 6) {
            while (*p == ' ') p++;
            if (!*p) break;
            fields[fi++] = p;
            while (*p && *p != ' ' && *p != '\n') p++;
            if (*p == ' ' || *p == '\n') {
                *p = '\0';
                p++;
            }
        }
        if (fi < 5) continue;

        /* Find " - " separator for fs_type */
        while (*p) {
            while (*p == ' ') p++;
            if (!*p) break;
            char *tok = p;
            while (*p && *p != ' ' && *p != '\n') p++;
            if (*p == ' ' || *p == '\n') {
                *p = '\0';
                p++;
            }
            if (strcmp(tok, "-") == 0) {
                while (*p == ' ') p++;
                fs = p;
                while (*p && *p != ' ' && *p != '\n') p++;
                if (*p) *p = '\0';
                break;
            }
        }

        unescape_proc_field(rt, fields[3], sizeof(rt));
        unescape_proc_field(mp, fields[4], sizeof(mp));

        if (strcmp(mp, vault) == 0) out->vault_mnt = 1;
        if (strcmp(mp, "/data/media") == 0 || strcmp(mp, "/data/media/0") == 0) out->has_media = 1;
        if (strcmp(mp, "/storage/emulated") == 0 || strcmp(mp, "/storage/emulated/0") == 0) {
            if (strstr(rt, "Hollow_Drive") || strstr(rt, "Drives/") || strstr(rt, "empty_ro")) {
                out->isolated = 1;
                break;
            }
            if (!fs || (strcmp(fs, "fuse") != 0 && strcmp(fs, "fuseblk") != 0)) {
                out->nonfuse = 1;
            }
        }
        if (strcmp(mp, dst_media) == 0 && strstr(rt, portal_needle) != NULL) out->dst_ok = 1;
        if (strcmp(mp, phone_dst) == 0 && strstr(rt, portal_needle) != NULL) out->phone_ok = 1;

        for (int k = 0; k < NUM_PORTAL_BASES; k++) {
            if (!host_base_exists[k]) continue;
            if (strcmp(mp, PORTAL_RUNTIME_BASES[k]) == 0 &&
                fs && (strcmp(fs, "fuse") == 0 || strcmp(fs, "fuseblk") == 0)) {
                out->fuse_b[k] = 1;
            }
            snprintf(base_target, sizeof(base_target), "%s/0/%s", PORTAL_RUNTIME_BASES[k], rel);
            if (strcmp(mp, base_target) == 0 && strstr(rt, portal_needle) != NULL) {
                out->bound_b[k] = 1;
            }
        }
    }
    fclose(f);
}

static void umount_portal_paths_in_pid(pid_t pid, const char *rel) {
    pid_t child = fork();
    if (child != 0) {
        if (child > 0) (void)wait_child_status(child);
        return;
    }
    if (pid > 0 && pid != getpid() && enter_pid_mnt_ns(pid) != 0) {
        _exit(0);
    }
    char tp[PATH_MAX];
    for (int i = 0; i < NUM_PORTAL_UNMOUNT_BASES; i++) {
        snprintf(tp, sizeof(tp), "%s/%s", PORTAL_UNMOUNT_BASES[i], rel);
        if (umount2(tp, 0) != 0 && errno != EINVAL && errno != ENOENT) {
            (void)umount2(tp, MNT_DETACH);
        }
    }
    _exit(0);
}

static void portal_unmount_all_ns_c(const char *rel) {
    char rel_needle[PATH_MAX];
    snprintf(rel_needle, sizeof(rel_needle), "/%s", rel);

    NsSet seen;
    seen.count = 0;

    DIR *dir = opendir("/proc");
    if (dir) {
        struct dirent *ent;
        while ((ent = readdir(dir)) != NULL) {
            if (!is_numeric_str(ent->d_name)) continue;
            pid_t p = (pid_t)atoi(ent->d_name);

            char mi_path[64];
            snprintf(mi_path, sizeof(mi_path), "/proc/%d/mountinfo", (int)p);
            FILE *f = fopen(mi_path, "r");
            if (!f) continue;

            int has_rel = 0;
            char line[MAX_PROC_LINE];
            char unesc[MAX_PROC_LINE];
            while (fgets(line, sizeof(line), f)) {
                unescape_proc_field(unesc, line, sizeof(unesc));
                if (strstr(unesc, rel_needle) != NULL) {
                    has_rel = 1;
                    break;
                }
            }
            fclose(f);
            if (!has_rel) continue;

            char ns[MAX_NS_LEN];
            if (read_proc_ns(p, ns, sizeof(ns)) == 0) {
                if (ns_set_contains(&seen, ns)) continue;
                ns_set_add(&seen, ns);
            }
            umount_portal_paths_in_pid(p, rel);
        }
        closedir(dir);
    }
    umount_portal_paths_in_pid(getpid(), rel);
}

static void bind_mount_if_needed(
    const char *src,
    uint64_t src_dev,
    uint64_t src_ino,
    const char *tp,
    int create_if_missing
) {
    struct stat st;
    if (stat(tp, &st) != 0) {
        if (!create_if_missing) return;
        if (mkdir_p(tp, 0775) != 0) return;
    } else if (!S_ISDIR(st.st_mode)) {
        return;
    } else if ((uint64_t)st.st_dev == src_dev && (uint64_t)st.st_ino == src_ino) {
        return;
    }
    (void)mount(src, tp, NULL, MS_BIND, NULL);
}

static void apply_portal_in_pid_c(
    pid_t pid,
    const char *src,
    uint64_t src_dev,
    uint64_t src_ino,
    const char *vault,
    const char *marker,
    const char *dm_dev,
    int use_discard,
    int enc_active,
    const char *dst_media,
    const char *phone_dst,
    const char *rel,
    const int host_base_exists[NUM_PORTAL_BASES],
    const PidMountInfoSummary *sum,
    int force_check
) {
    if (sum->isolated) return;
    if (!force_check && !sum->nonfuse && !sum->has_media) return;

    int need_vault = (enc_active && !sum->vault_mnt && dm_dev[0] != '\0');
    int need_dst = (force_check || !sum->dst_ok);
    int need_phone = (sum->nonfuse && !sum->phone_ok);
    int extra_count = 0;
    for (int k = 0; k < NUM_PORTAL_BASES; k++) {
        if (host_base_exists[k] && !sum->fuse_b[k] && !sum->bound_b[k]) {
            extra_count++;
        }
    }

    if (!need_vault && !need_dst && !need_phone && extra_count == 0) {
        return;
    }

    pid_t child = fork();
    if (child != 0) {
        if (child > 0) (void)wait_child_status(child);
        return;
    }
    if (pid > 0 && pid != getpid() && enter_pid_mnt_ns(pid) != 0) {
        _exit(0);
    }

    if (need_vault) {
        char mpath[PATH_MAX];
        snprintf(mpath, sizeof(mpath), "%s/%s", vault, marker);
        if (access(mpath, F_OK) != 0) {
            if (mount(dm_dev, vault, "ext4", MS_NOATIME, use_discard ? "discard" : NULL) != 0 && use_discard) {
                (void)mount(dm_dev, vault, "ext4", MS_NOATIME, NULL);
            }
        }
    }

    if (need_dst) {
        bind_mount_if_needed(src, src_dev, src_ino, dst_media, 0);
    }
    if (need_phone) {
        bind_mount_if_needed(src, src_dev, src_ino, phone_dst, 1);
    }
    if (extra_count > 0) {
        char tp[PATH_MAX];
        for (int k = 0; k < NUM_PORTAL_BASES; k++) {
            if (host_base_exists[k] && !sum->fuse_b[k] && !sum->bound_b[k]) {
                snprintf(tp, sizeof(tp), "%s/0/%s", PORTAL_RUNTIME_BASES[k], rel);
                bind_mount_if_needed(src, src_dev, src_ino, tp, 1);
            }
        }
    }
    _exit(0);
}

/*
 * Subcommand: portal-mount <vault> <src> <rel> <dst_media> <phone_dst> <my_pid> <enc_active> <dm_name> <marker> <portal_needle>
 */
static int cmd_portal_mount(int argc, char **argv) {
    if (argc < 12) {
        fprintf(stderr, "usage: hollow_dm portal-mount <vault> <src> <rel> <dst_media> <phone_dst> <my_pid> <enc_active> <dm_name> <marker> <portal_needle>\n");
        return 2;
    }
    const char *vault = argv[2];
    const char *src = argv[3];
    const char *rel = argv[4];
    const char *dst_media = argv[5];
    const char *phone_dst = argv[6];
    pid_t my_pid = (pid_t)atoi(argv[7]);
    int enc_active = atoi(argv[8]);
    const char *dm_name = argv[9];
    const char *marker = argv[10];
    const char *portal_needle = argv[11];

    uint64_t src_dev = 0, src_ino = 0;
    if (stat_dev_ino_in_pid(1, src, &src_dev, &src_ino) != 0) {
        if (stat_dev_ino_in_pid(getpid(), src, &src_dev, &src_ino) != 0) {
            fprintf(stderr, "ERROR: Invalid Portal source inode (%s)\n", src);
            return 11;
        }
    }

    char dm_dev[64] = {0};
    int use_discard = 0;
    if (enc_active) {
        (void)dm_get_status_dev(dm_name, dm_dev, sizeof(dm_dev));
        (void)proc_mounts_has(1, vault, &use_discard);
    }

    int host_base_exists[NUM_PORTAL_BASES];
    char probe_base[PATH_MAX];
    for (int k = 0; k < NUM_PORTAL_BASES; k++) {
        struct stat bst;
        snprintf(probe_base, sizeof(probe_base), "%s/0", PORTAL_RUNTIME_BASES[k]);
        host_base_exists[k] = (stat(probe_base, &bst) == 0 && S_ISDIR(bst.st_mode)) ? 1 : 0;
    }

    NsSet seen;
    seen.count = 0;
    PidMountInfoSummary sum;

    /* 1. Mount in PID 1 first so master:N propagation reaches child namespaces */
    char ns1[MAX_NS_LEN];
    if (read_proc_ns(1, ns1, sizeof(ns1)) == 0) ns_set_add(&seen, ns1);
    inspect_mountinfo_c(1, vault, dst_media, phone_dst, rel, portal_needle, host_base_exists, &sum);
    apply_portal_in_pid_c(1, src, src_dev, src_ino, vault, marker, dm_dev, use_discard, enc_active,
                          dst_media, phone_dst, rel, host_base_exists, &sum, 1);

    /* 2. Single /proc pass across daemons, zygotes, HollowMount, and all active non-isolated apps */
    pid_t mp_pid = -1;
    DIR *dir = opendir("/proc");
    if (dir) {
        struct dirent *ent;
        while ((ent = readdir(dir)) != NULL) {
            if (!is_numeric_str(ent->d_name)) continue;
            pid_t p = (pid_t)atoi(ent->d_name);
            if (p <= 1) continue;

            char cmd[256] = {0};
            (void)read_proc_cmdline_arg0(p, cmd, sizeof(cmd));
            if (mp_pid <= 0 && is_mediaprovider_cmd(cmd)) {
                mp_pid = p;
            }

            char ns[MAX_NS_LEN];
            if (read_proc_ns(p, ns, sizeof(ns)) == 0) {
                if (ns_set_contains(&seen, ns)) continue;
                ns_set_add(&seen, ns);
            }

            int force = (p == my_pid || is_zygote_or_daemon_cmd(cmd) || strcmp(cmd, "installd") == 0) ? 1 : 0;
            inspect_mountinfo_c(p, vault, dst_media, phone_dst, rel, portal_needle, host_base_exists, &sum);
            apply_portal_in_pid_c(p, src, src_dev, src_ino, vault, marker, dm_dev, use_discard, enc_active,
                                  dst_media, phone_dst, rel, host_base_exists, &sum, force);
        }
        closedir(dir);
    }

    /* 3. Verify PID 1 and MediaProvider point strictly to SRC */
    uint64_t v_dev = 0, v_ino = 0;
    if (stat_dev_ino_in_pid(1, dst_media, &v_dev, &v_ino) != 0 || v_dev != src_dev || v_ino != src_ino) {
        fprintf(stderr, "ERROR: PID 1 bind verification failed (src=%llu:%llu, dst=%llu:%llu)\n",
                (unsigned long long)src_dev, (unsigned long long)src_ino,
                (unsigned long long)v_dev, (unsigned long long)v_ino);
        return 14;
    }

    if (mp_pid > 0) {
        uint64_t mp_dev = 0, mp_ino = 0;
        if (stat_dev_ino_in_pid(mp_pid, dst_media, &mp_dev, &mp_ino) != 0 || mp_dev != src_dev || mp_ino != src_ino) {
            fprintf(stderr, "ERROR: MediaProvider (pid=%d) bind verification failed (src=%llu:%llu, dst=%llu:%llu)\n",
                    (int)mp_pid, (unsigned long long)src_dev, (unsigned long long)src_ino,
                    (unsigned long long)mp_dev, (unsigned long long)mp_ino);
            return 15;
        }
    }

    printf("PORTAL_MOUNTED_OK:%llu:%llu ENGINE=NATIVE\n", (unsigned long long)src_dev, (unsigned long long)src_ino);
    return 0;
}

/*
 * Subcommand: portal-umount <rel>
 */
static int cmd_portal_umount(int argc, char **argv) {
    if (argc < 3) {
        fprintf(stderr, "usage: hollow_dm portal-umount <rel>\n");
        return 2;
    }
    portal_unmount_all_ns_c(argv[2]);
    printf("PORTAL_UNMOUNT_OK ENGINE=NATIVE\n");
    return 0;
}

/*
 * Subcommand: portal-status <src> <dst_media>
 */
static int cmd_portal_status(int argc, char **argv) {
    if (argc < 4) {
        fprintf(stderr, "usage: hollow_dm portal-status <src> <dst_media>\n");
        return 2;
    }
    const char *src = argv[2];
    const char *dst_media = argv[3];

    uint64_t src_dev = 0, src_ino = 0;
    if (stat_dev_ino_in_pid(1, src, &src_dev, &src_ino) != 0) {
        (void)stat_dev_ino_in_pid(getpid(), src, &src_dev, &src_ino);
    }
    uint64_t dst1_dev = 0, dst1_ino = 0;
    int ok1 = (stat_dev_ino_in_pid(1, dst_media, &dst1_dev, &dst1_ino) == 0);

    pid_t mp_pid = -1;
    DIR *dir = opendir("/proc");
    if (dir) {
        struct dirent *ent;
        while ((ent = readdir(dir)) != NULL) {
            if (!is_numeric_str(ent->d_name)) continue;
            pid_t p = (pid_t)atoi(ent->d_name);
            char cmd[256] = {0};
            if (read_proc_cmdline_arg0(p, cmd, sizeof(cmd)) == 0 && is_mediaprovider_cmd(cmd)) {
                mp_pid = p;
                break;
            }
        }
        closedir(dir);
    }

    uint64_t mp_dev = 0, mp_ino = 0;
    int ok_mp = (mp_pid > 0) ? (stat_dev_ino_in_pid(mp_pid, dst_media, &mp_dev, &mp_ino) == 0) : 0;

    int match1 = (src_dev != 0 && ok1 && dst1_dev == src_dev && dst1_ino == src_ino) ? 1 : 0;
    int match_mp = (mp_pid <= 0 || (src_dev != 0 && ok_mp && mp_dev == src_dev && mp_ino == src_ino)) ? 1 : 0;

    printf("MATCH_1=%d MATCH_MP=%d SRC=%llu:%llu DST1=%llu:%llu DSTMP=%llu:%llu ENGINE=NATIVE\n",
           match1, match_mp,
           (unsigned long long)src_dev, (unsigned long long)src_ino,
           (unsigned long long)dst1_dev, (unsigned long long)dst1_ino,
           (unsigned long long)mp_dev, (unsigned long long)mp_ino);
    return 0;
}

int hollow_ns_dispatch(int argc, char **argv) {
    if (strcmp(argv[1], "statvfs") == 0) {
        return cmd_statvfs(argc, argv);
    }
    if (strcmp(argv[1], "ns-mount-ext4") == 0) {
        return cmd_ns_mount_ext4(argc, argv);
    }
    if (strcmp(argv[1], "ns-umount-all") == 0) {
        return cmd_ns_umount_all(argc, argv);
    }
    if (strcmp(argv[1], "vault-probe") == 0) {
        return cmd_vault_probe(argc, argv);
    }
    if (strcmp(argv[1], "portal-mount") == 0) {
        return cmd_portal_mount(argc, argv);
    }
    if (strcmp(argv[1], "portal-umount") == 0) {
        return cmd_portal_umount(argc, argv);
    }
    if (strcmp(argv[1], "portal-status") == 0) {
        return cmd_portal_status(argc, argv);
    }
    return -1;
}

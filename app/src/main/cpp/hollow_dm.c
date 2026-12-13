/*
 * hollow_dm.c — Minimal, zero-dependency Linux Device-Mapper dm-crypt ioctl helper for Hollow Mount.
 *
 * Compiled as a PIE executable packaged as libhollow_dm.so inside jniLibs so root (`su`) can
 * create, query, wipe-key, and remove kernel `dm-crypt` (AES-256-XTS) devices directly via
 * /dev/device-mapper without relying on external cryptsetup/dmsetup binaries or AOSP dmctl's
 * limited target parser.
 *
 * Security properties:
 *  - Hex key is read exclusively from stdin (never argv), preventing /proc/<pid>/cmdline leaks.
 *  - Key memory is explicitly scrubbed with a volatile loop before exit.
 *
 * Usage:
 *   libhollow_dm.so create <name> <sectors> <cipher> <backing_dev> [opt_params...]   (key on stdin)
 *   libhollow_dm.so remove <name>
 *   libhollow_dm.so status <name>
 *   libhollow_dm.so wipe-key <name>
 */

#define _GNU_SOURCE
#include "hollow_dm.h"
#include <errno.h>
#include <fcntl.h>
#include <linux/dm-ioctl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/stat.h>
#include <sys/sysmacros.h>
#include <unistd.h>

#define DM_BUF_SIZE 16384
#define MAX_KEY_HEX 512

static void secure_zero(void *ptr, size_t len) {
    volatile unsigned char *p = (volatile unsigned char *)ptr;
    while (len--) {
        *p++ = 0;
    }
}

static int open_dm_control(void) {
    int fd = open("/dev/device-mapper", O_RDWR | O_CLOEXEC);
    if (fd < 0) {
        fd = open("/dev/mapper/control", O_RDWR | O_CLOEXEC);
    }
    if (fd < 0) {
        fprintf(stderr, "hollow_dm: open /dev/device-mapper failed: %s\n", strerror(errno));
    }
    return fd;
}

static void init_dm_ioctl(struct dm_ioctl *dm, size_t buf_size, const char *name) {
    memset(dm, 0, buf_size);
    dm->version[0] = DM_VERSION_MAJOR;
    dm->version[1] = 0;
    dm->version[2] = 0;
    dm->data_size = (uint32_t)buf_size;
    dm->data_start = sizeof(struct dm_ioctl);
    if (name != NULL) {
        strncpy(dm->name, name, sizeof(dm->name) - 1);
    }
}

static int read_hex_key_stdin(char *out, size_t out_size) {
    char raw[MAX_KEY_HEX + 64];
    memset(raw, 0, sizeof(raw));
    size_t total = 0;
    while (total < sizeof(raw) - 1) {
        ssize_t n = read(STDIN_FILENO, raw + total, sizeof(raw) - 1 - total);
        if (n < 0) {
            if (errno == EINTR) continue;
            secure_zero(raw, sizeof(raw));
            return -1;
        }
        if (n == 0) break;
        total += (size_t)n;
    }

    size_t j = 0;
    for (size_t i = 0; i < total && j < out_size - 1; i++) {
        char c = raw[i];
        if ((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F')) {
            out[j++] = c;
        }
    }
    out[j] = '\0';
    secure_zero(raw, sizeof(raw));
    /* AES-256-XTS requires 64 bytes (128 hex chars); AES-128/256-CBC requires 32/64 hex chars */
    if (j < 32 || (j % 2) != 0) {
        return -1;
    }
    return (int)j;
}

static int dm_remove_by_name(int fd, const char *name) {
    unsigned char buf[sizeof(struct dm_ioctl) + 256];
    struct dm_ioctl *dm = (struct dm_ioctl *)buf;
    init_dm_ioctl(dm, sizeof(buf), name);
    if (ioctl(fd, DM_DEV_REMOVE, dm) < 0) {
        return -errno;
    }
    return 0;
}

static unsigned int decode_dm_major(uint64_t dev) {
    return (unsigned int)(((dev >> 8) & 0xfffu) | ((dev >> 32) & ~0xfffu));
}

static unsigned int decode_dm_minor(uint64_t dev) {
    return (unsigned int)((dev & 0xffu) | ((dev >> 12) & ~0xffu));
}

static int ensure_dm_block_node(uint64_t dm_dev, char *out_path, size_t out_size) {
    unsigned int maj = decode_dm_major(dm_dev);
    unsigned int min_num = decode_dm_minor(dm_dev);
    dev_t target_dev = makedev(maj, min_num);
    struct stat st;

    snprintf(out_path, out_size, "/dev/block/dm-%u", min_num);

    /* Wait briefly for ueventd to populate /dev/block/dm-<minor> before creating node directly */
    for (int i = 0; i < 3; i++) {
        if (stat(out_path, &st) == 0 && S_ISBLK(st.st_mode)) {
            return 0;
        }
        usleep(5000);
    }

    /* Directly create /dev/block/dm-<minor> if ueventd did not create it */
    (void)mkdir("/dev/block", 0755);
    if (mknod(out_path, S_IFBLK | 0600, target_dev) == 0 || errno == EEXIST) {
        if (stat(out_path, &st) == 0 && S_ISBLK(st.st_mode)) {
            return 0;
        }
    }

    /* Fallback to /dev/dm-<minor> if /dev/block is restricted */
    snprintf(out_path, out_size, "/dev/dm-%u", min_num);
    if (stat(out_path, &st) == 0 && S_ISBLK(st.st_mode)) {
        return 0;
    }
    if (mknod(out_path, S_IFBLK | 0600, target_dev) == 0 || errno == EEXIST) {
        if (stat(out_path, &st) == 0 && S_ISBLK(st.st_mode)) {
            return 0;
        }
    }

    fprintf(stderr, "hollow_dm: block node creation failed for %u:%u (%s)\n", maj, min_num, strerror(errno));
    return -1;
}

int dm_get_status_dev(const char *name, char *out_path, size_t out_size) {
    int fd = open_dm_control();
    if (fd < 0) return 1;

    unsigned char buf[sizeof(struct dm_ioctl) + 256];
    struct dm_ioctl *dm = (struct dm_ioctl *)buf;
    init_dm_ioctl(dm, sizeof(buf), name);

    if (ioctl(fd, DM_DEV_STATUS, dm) < 0) {
        int err = errno;
        close(fd);
        if (err == ENXIO) {
            return 2;
        }
        fprintf(stderr, "hollow_dm: status failed: %s\n", strerror(err));
        return 1;
    }

    if (ensure_dm_block_node(dm->dev, out_path, out_size) < 0) {
        close(fd);
        return 1;
    }
    close(fd);
    return 0;
}

static int cmd_status(const char *name) {
    char dev_path[64];
    int rc = dm_get_status_dev(name, dev_path, sizeof(dev_path));
    if (rc == 0) {
        printf("%s\n", dev_path);
    }
    return rc;
}

static int cmd_wipe_key(const char *name) {
    int fd = open_dm_control();
    if (fd < 0) return 1;

    unsigned char buf[sizeof(struct dm_ioctl) + sizeof(struct dm_target_msg) + 64];
    struct dm_ioctl *dm = (struct dm_ioctl *)buf;
    init_dm_ioctl(dm, sizeof(buf), name);

    struct dm_target_msg *msg = (struct dm_target_msg *)(buf + dm->data_start);
    msg->sector = 0;
    strcpy(msg->message, "key wipe");

    if (ioctl(fd, DM_TARGET_MSG, dm) < 0) {
        fprintf(stderr, "hollow_dm: key wipe failed: %s\n", strerror(errno));
        close(fd);
        return 1;
    }
    close(fd);
    return 0;
}

static int cmd_remove(const char *name) {
    int fd = open_dm_control();
    if (fd < 0) return 1;

    /* Best-effort suspend + key wipe before device removal so key bytes are zeroized immediately */
    unsigned char buf[sizeof(struct dm_ioctl) + sizeof(struct dm_target_msg) + 64];
    struct dm_ioctl *dm = (struct dm_ioctl *)buf;
    init_dm_ioctl(dm, sizeof(buf), name);
    dm->flags = DM_SUSPEND_FLAG;
    (void)ioctl(fd, DM_DEV_SUSPEND, dm);

    init_dm_ioctl(dm, sizeof(buf), name);
    struct dm_target_msg *msg = (struct dm_target_msg *)(buf + dm->data_start);
    msg->sector = 0;
    strcpy(msg->message, "key wipe");
    (void)ioctl(fd, DM_TARGET_MSG, dm);

    int rc = dm_remove_by_name(fd, name);
    close(fd);
    if (rc < 0 && rc != -ENXIO) {
        fprintf(stderr, "hollow_dm: remove failed: %s\n", strerror(-rc));
        return 1;
    }
    return 0;
}

static int cmd_verify(const char *dev_path) {
    int fd = open(dev_path, O_RDWR | O_SYNC | O_CLOEXEC);
    if (fd < 0) {
        fprintf(stderr, "hollow_dm: verify open(%s) failed: %s\n", dev_path, strerror(errno));
        return 1;
    }
    unsigned char zeros[4096];
    memset(zeros, 0, sizeof(zeros));
    ssize_t n = pwrite(fd, zeros, sizeof(zeros), 0);
    if (n != (ssize_t)sizeof(zeros)) {
        int err = (n < 0) ? errno : EIO;
        fprintf(stderr, "hollow_dm: verify pwrite(%s) failed: %s\n", dev_path, strerror(err));
        close(fd);
        return 1;
    }
    if (fsync(fd) < 0) {
        fprintf(stderr, "hollow_dm: verify fsync(%s) failed: %s\n", dev_path, strerror(errno));
        close(fd);
        return 1;
    }
    close(fd);
    return 0;
}

static int cmd_create(int argc, char **argv) {
    if (argc < 6) {
        fprintf(stderr, "usage: hollow_dm create <name> <sectors> <cipher> <backing_dev> [opt_params...]\n");
        return 2;
    }
    const char *name = argv[2];
    unsigned long long sectors = strtoull(argv[3], NULL, 10);
    const char *cipher = argv[4];
    const char *backing_dev = argv[5];

    if (sectors == 0) {
        fprintf(stderr, "hollow_dm: invalid sector count\n");
        return 2;
    }

    char key_hex[MAX_KEY_HEX + 2];
    memset(key_hex, 0, sizeof(key_hex));
    if (read_hex_key_stdin(key_hex, sizeof(key_hex)) < 0) {
        fprintf(stderr, "hollow_dm: invalid or missing hex key on stdin\n");
        secure_zero(key_hex, sizeof(key_hex));
        return 2;
    }

    int fd = open_dm_control();
    if (fd < 0) {
        secure_zero(key_hex, sizeof(key_hex));
        return 1;
    }

    unsigned char *buf = (unsigned char *)calloc(1, DM_BUF_SIZE);
    if (!buf) {
        secure_zero(key_hex, sizeof(key_hex));
        close(fd);
        return 1;
    }

    /* 1. Create empty DM device */
    struct dm_ioctl *dm = (struct dm_ioctl *)buf;
    init_dm_ioctl(dm, DM_BUF_SIZE, name);
    snprintf(dm->uuid, sizeof(dm->uuid), "HOLLOW-CRYPT-%s", name);
    if (ioctl(fd, DM_DEV_CREATE, dm) < 0) {
        fprintf(stderr, "hollow_dm: DM_DEV_CREATE failed: %s\n", strerror(errno));
        secure_zero(key_hex, sizeof(key_hex));
        secure_zero(buf, DM_BUF_SIZE);
        free(buf);
        close(fd);
        return 1;
    }

    /* 2. Load dm-crypt table: <cipher> <key_hex> 0 <backing_dev> 0 [optional params] */
    init_dm_ioctl(dm, DM_BUF_SIZE, name);
    dm->target_count = 1;

    struct dm_target_spec *spec = (struct dm_target_spec *)(buf + dm->data_start);
    spec->sector_start = 0;
    spec->length = (uint64_t)sectors;
    spec->status = 0;
    strncpy(spec->target_type, "crypt", sizeof(spec->target_type) - 1);

    char *params = (char *)(spec + 1);
    size_t params_cap = DM_BUF_SIZE - dm->data_start - sizeof(struct dm_target_spec) - 16;
    int written = snprintf(params, params_cap, "%s %s 0 %s 0", cipher, key_hex, backing_dev);
    secure_zero(key_hex, sizeof(key_hex));

    if (written < 0 || (size_t)written >= params_cap) {
        fprintf(stderr, "hollow_dm: target params overflow\n");
        dm_remove_by_name(fd, name);
        secure_zero(buf, DM_BUF_SIZE);
        free(buf);
        close(fd);
        return 1;
    }

    size_t pos = (size_t)written;
    for (int i = 6; i < argc; i++) {
        int add = snprintf(params + pos, params_cap - pos, " %s", argv[i]);
        if (add < 0 || pos + (size_t)add >= params_cap) break;
        pos += (size_t)add;
    }
    params[pos] = '\0';

    size_t spec_len = sizeof(struct dm_target_spec) + pos + 1;
    spec_len = (spec_len + 7u) & ~7u; /* 8-byte alignment required by dm-ioctl */
    spec->next = (uint32_t)spec_len;

    if (ioctl(fd, DM_TABLE_LOAD, dm) < 0) {
        fprintf(stderr, "hollow_dm: DM_TABLE_LOAD failed: %s\n", strerror(errno));
        dm_remove_by_name(fd, name);
        secure_zero(buf, DM_BUF_SIZE);
        free(buf);
        close(fd);
        return 1;
    }

    /* 3. Resume device (flags = 0 -> resume active table) */
    init_dm_ioctl(dm, DM_BUF_SIZE, name);
    dm->flags = 0;
    if (ioctl(fd, DM_DEV_SUSPEND, dm) < 0) {
        fprintf(stderr, "hollow_dm: DM_DEV_SUSPEND(resume) failed: %s\n", strerror(errno));
        dm_remove_by_name(fd, name);
        secure_zero(buf, DM_BUF_SIZE);
        free(buf);
        close(fd);
        return 1;
    }

    char dev_path[64];
    if (ensure_dm_block_node(dm->dev, dev_path, sizeof(dev_path)) < 0) {
        dm_remove_by_name(fd, name);
        secure_zero(buf, DM_BUF_SIZE);
        free(buf);
        close(fd);
        return 1;
    }
    printf("%s\n", dev_path);

    secure_zero(buf, DM_BUF_SIZE);
    free(buf);
    close(fd);
    return 0;
}

int main(int argc, char **argv) {
    if (argc < 3) {
        fprintf(stderr, "usage: hollow_dm <create|remove|status|wipe-key> <name> [...]\n");
        return 2;
    }
    if (strcmp(argv[1], "create") == 0) {
        return cmd_create(argc, argv);
    }
    if (strcmp(argv[1], "remove") == 0) {
        return cmd_remove(argv[2]);
    }
    if (strcmp(argv[1], "status") == 0) {
        return cmd_status(argv[2]);
    }
    if (strcmp(argv[1], "wipe-key") == 0) {
        return cmd_wipe_key(argv[2]);
    }
    if (strcmp(argv[1], "verify") == 0) {
        return cmd_verify(argv[2]);
    }
    int ns_rc = hollow_ns_dispatch(argc, argv);
    if (ns_rc >= 0) {
        return ns_rc;
    }
    fprintf(stderr, "hollow_dm: unknown command '%s'\n", argv[1]);
    return 2;
}

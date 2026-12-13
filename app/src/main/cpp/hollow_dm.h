#ifndef HOLLOW_DM_H
#define HOLLOW_DM_H

#include <stddef.h>

/* Shared dm-crypt status helper from hollow_dm.c:
 * Returns 0 and writes /dev/block/dm-N into out_path if device exists,
 * 2 if ENXIO (not active), 1 on other error. */
int dm_get_status_dev(const char *name, char *out_path, size_t out_size);

/* Native namespace, mount, portal, and statvfs subcommands implemented in hollow_ns.c */
int hollow_ns_dispatch(int argc, char **argv);

#endif /* HOLLOW_DM_H */

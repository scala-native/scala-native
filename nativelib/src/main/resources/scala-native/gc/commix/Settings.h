#ifndef COMMIX_SETTINGS_H
#define COMMIX_SETTINGS_H

#include "immix_commix/Settings.h"

// =============================================================================
// Commix Settings API
// =============================================================================
double Settings_MaxMarkTimeRatio(void);
double Settings_MinFreeRatio(void);
double Settings_MaxFreeRatio(void);
int Settings_GCThreadCount(void);
int Settings_GCThreadCountFromEnv(void);
int Settings_ResolveGCThreadCount(int envCount);

#endif // COMMIX_SETTINGS_H

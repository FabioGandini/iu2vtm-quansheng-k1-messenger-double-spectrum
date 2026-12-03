#ifndef APPS_GPSMAP_FORMAT_H
#define APPS_GPSMAP_FORMAT_H

/* Scoped offline-map storage. The UART service may mutate this region only. */
#define GPS_MAP_REGION_BASE       0x00160000u
#define GPS_MAP_REGION_SIZE       0x000A0000u
#define GPS_MAP_SECTOR_SIZE       0x00001000u
#define GPS_MAP_WRITE_CHUNK       128u
#define GPS_MAP_PROTOCOL_VERSION  1u

#define GPS_MAP_HEADER_ADDRESS    GPS_MAP_REGION_BASE
#define GPS_MAP_TILE_ADDRESS      (GPS_MAP_REGION_BASE + GPS_MAP_SECTOR_SIZE)
#define GPS_MAP_MAGIC             0x504d5655u /* "UVMP" */
#define GPS_MAP_FORMAT_VERSION    5u
#define GPS_MAP_COMMITTED         1u
#define GPS_MAP_FORMAT_ST7565     1u
#define GPS_MAP_HEADER_SIZE       240u
#define GPS_MAP_TILE_SIZE         1024u
#define GPS_MAP_LEVEL_COUNT       5u
#define GPS_MAP_LEVELS_OFFSET     80u
#define GPS_MAP_LEVEL_SIZE        32u

#endif

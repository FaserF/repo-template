ifeq ($(strip $(DEVKITPRO)),)
$(error "Please set DEVKITPRO in your environment.")
endif

TOPDIR ?= $(CURDIR)
include $(DEVKITPRO)/libnx/switch_rules

TARGET      := cevlon-mqtt
BUILD       := build
SOURCES     := source ../common/src
INCLUDES    := ../common/include
CONFIG_JSON := cevlon-mqtt.json

ARCH        := -march=armv8-a+crc+crypto -mtune=cortex-a57 -mtp=soft -fPIE
CFLAGS      := -g -Wall -O2 -ffunction-sections $(ARCH) $(INCLUDE) -D__SWITCH__
CXXFLAGS    := $(CFLAGS) -std=gnu++17 -fno-exceptions
LDFLAGS     = -specs=$(DEVKITPRO)/libnx/switch.specs -g $(ARCH) -Wl,-Map,$(notdir $*.map)
LIBS        := -lnx
LIBDIRS     := $(LIBNX)

export LD   := $(CXX)

ifneq ($(BUILD),$(notdir $(CURDIR)))

export OUTPUT   := $(CURDIR)/$(TARGET)
export TOPDIR   := $(CURDIR)
export VPATH    := $(foreach dir,$(SOURCES),$(CURDIR)/$(dir))
export DEPSDIR  := $(CURDIR)/$(BUILD)

CPPFILES        := $(notdir $(wildcard source/*.cpp)) cevlon_config.cpp cevlon_mqtt_proto.cpp cevlon_ulaunch_ctl.cpp
export OFILES   := $(CPPFILES:.cpp=.o)
export INCLUDE  := $(foreach dir,$(INCLUDES),-I$(CURDIR)/$(dir)) $(foreach dir,$(LIBDIRS),-I$(dir)/include)
export LIBPATHS := $(foreach dir,$(LIBDIRS),-L$(dir)/lib)

.PHONY: $(BUILD) clean all

all: $(BUILD)

$(BUILD):
	@[ -d $@ ] || mkdir -p $@
	@$(MAKE) --no-print-directory -C $(BUILD) -f $(CURDIR)/Makefile

clean:
	@rm -fr $(BUILD) $(TARGET).nsp $(TARGET).elf

else

DEPENDS := $(OFILES:.o=.d)

$(OUTPUT).nsp: $(OUTPUT).elf $(TOPDIR)/$(CONFIG_JSON)
	@mkdir -p $(dir $@)exefs
	@elf2nso $(OUTPUT).elf $(dir $@)exefs/main
	@npdmtool $(TOPDIR)/$(CONFIG_JSON) $(dir $@)exefs/main.npdm
	@build_pfs0 $(dir $@)exefs $(OUTPUT).nsp
	@echo "built ... $(notdir $@)"

$(OUTPUT).elf: $(OFILES)

-include $(DEPENDS)

endif

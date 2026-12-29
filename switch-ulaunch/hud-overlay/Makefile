ifeq ($(strip $(DEVKITPRO)),)
$(error "Please set DEVKITPRO in your environment.")
endif

TOPDIR ?= $(CURDIR)
include $(DEVKITPRO)/libnx/switch_rules

TARGET       := cevlon-hud
BUILD        := build
SOURCES      := source ../common/src
LIBTESLA_DIR ?= ../third_party/libtesla
INCLUDES     := ../common/include $(LIBTESLA_DIR)/include
NO_ICON      := 1

APP_TITLE    := Cevlon HUD
APP_AUTHOR   := FaserF
APP_VERSION  ?= 1.0.0

ARCH         := -march=armv8-a+crc+crypto -mtune=cortex-a57 -mtp=soft -fPIE
CFLAGS       := -g -Wall -O2 -ffunction-sections $(ARCH) $(INCLUDE) -D__SWITCH__
CXXFLAGS     := $(CFLAGS) -fno-exceptions -std=c++20
LDFLAGS      = -specs=$(DEVKITPRO)/libnx/switch.specs -g $(ARCH) -Wl,-Map,$(notdir $*.map)
LIBS         := -lnx -lm
LIBDIRS      := $(PORTLIBS) $(LIBNX)

export LD    := $(CXX)

ifneq ($(BUILD),$(notdir $(CURDIR)))

export OUTPUT   := $(CURDIR)/$(TARGET)
export TOPDIR   := $(CURDIR)
export VPATH    := $(foreach dir,$(SOURCES),$(CURDIR)/$(dir))
export DEPSDIR  := $(CURDIR)/$(BUILD)

CPPFILES        := $(notdir $(wildcard source/*.cpp)) cevlon_ulaunch_ctl.cpp
export OFILES   := $(CPPFILES:.cpp=.o)
export INCLUDE  := $(foreach dir,$(INCLUDES),-I$(abspath $(dir))) $(foreach dir,$(LIBDIRS),-I$(dir)/include)
export LIBPATHS := $(foreach dir,$(LIBDIRS),-L$(dir)/lib)

.PHONY: $(BUILD) clean all

all: $(BUILD)

$(BUILD):
	@[ -d $@ ] || mkdir -p $@
	@$(MAKE) --no-print-directory -C $(BUILD) -f $(CURDIR)/Makefile

clean:
	@rm -fr $(BUILD) $(TARGET).ovl $(TARGET).nro $(TARGET).nacp $(TARGET).elf

else

DEPENDS := $(OFILES:.o=.d)

$(OUTPUT).ovl: $(OUTPUT).nro
	@cp $(OUTPUT).nro $(OUTPUT).ovl
	@echo "built ... $(notdir $@)"

$(OUTPUT).nro: $(OUTPUT).elf $(OUTPUT).nacp
$(OUTPUT).elf: $(OFILES)

-include $(DEPENDS)

endif

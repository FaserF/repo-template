"""Generic fleet deployment triggers (MCPHub/ADB and MQTT webhook)."""

from faserf_morphe.deploy.adb_deployer import (
    DeployResult,
    HttpPoster,
    deploy_to_mcphub_adb,
    deploy_to_targets,
    publish_mqtt_trigger,
    resolve_package_name,
)

__all__ = [
    "DeployResult",
    "HttpPoster",
    "deploy_to_mcphub_adb",
    "deploy_to_targets",
    "publish_mqtt_trigger",
    "resolve_package_name",
]

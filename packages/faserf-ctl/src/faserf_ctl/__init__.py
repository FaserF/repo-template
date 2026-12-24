"""Unified app control CLI, transports, YAML flow runner, and coverage checker."""

from faserf_ctl.coverage import (
    CoverageReport,
    evaluate_coverage,
    render_markdown_report,
)
from faserf_ctl.protocol import (
    ControlClient,
    ControlError,
    ControlProtocolError,
    ControlRequest,
    ControlResponse,
    ControlTransport,
    resolve_json_path,
)
from faserf_ctl.runner import (
    FlowResult,
    RunSummary,
    StepResult,
    run_flows,
    write_junit_xml,
)
from faserf_ctl.transports import AdbTransport, DesktopTransport

__version__ = "10.1.0"

__all__ = [
    "AdbTransport",
    "ControlClient",
    "ControlError",
    "ControlProtocolError",
    "ControlRequest",
    "ControlResponse",
    "ControlTransport",
    "CoverageReport",
    "DesktopTransport",
    "FlowResult",
    "RunSummary",
    "StepResult",
    "__version__",
    "evaluate_coverage",
    "render_markdown_report",
    "resolve_json_path",
    "run_flows",
    "write_junit_xml",
]

/**
 * Cross-cutting web infrastructure shared by every product module: one error format (RFC 9457 problem details)
 * and one request id per call in the logs. It depends on no product module; product modules never need to
 * reference it, because it applies to every controller automatically.
 */
package com.deepwater.common.web;

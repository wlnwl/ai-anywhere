/** Errors raised before the connector attempted the native send. Ambiguous transport errors stay unconfirmed. */
export function definitelyNotSubmitted(code: string) {
  return ['turn_not_sent', 'message_required', 'desktop_input_pipe_missing', 'legacy_session_state_unavailable',
    'desktop_input_available', 'legacy_session_native_available', 'legacy_session_busy', 'thread_active_writer_conflict',
    'desktop_app_unavailable', 'desktop_image_unsupported', 'desktop_text_delivery_unavailable',
    'desktop_text_delivery_text_only', 'connector_request_limit', 'attachment_path_not_allowed',
    'attachment_not_found', 'attachment_file_changed', 'attachment_content_mismatch'].includes(code);
}

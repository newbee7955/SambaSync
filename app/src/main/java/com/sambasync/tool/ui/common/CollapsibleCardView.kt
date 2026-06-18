package com.sambasync.tool.ui.common

import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import com.google.android.material.card.MaterialCardView
import com.sambasync.tool.R

/**
 * A collapsible card view component that can expand/collapse to show/hide content.
 *
 * Supports setting title, icon, and content through XML attributes or programmatically.
 * Provides smooth arrow rotation animation when toggling expanded state.
 *
 * XML Attributes:
 * - cardTitle: The title text displayed in the header
 * - cardIcon: A drawable resource for the icon
 * - expanded: Initial expanded state (default: false)
 */
class CollapsibleCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val headerCard: MaterialCardView
    private val iconView: ImageView
    private val titleView: TextView
    private val expandArrow: ImageView
    private val contentContainer: FrameLayout

    private var isExpanded: Boolean = false
    private var animator: ValueAnimator? = null

    /**
     * Callback invoked when the expanded state changes.
     */
    var onExpandStateChanged: ((isExpanded: Boolean) -> Unit)? = null

    init {
        val view = LayoutInflater.from(context).inflate(R.layout.view_collapsible_card, this, true)
        headerCard = view.findViewById(R.id.headerCard)
        iconView = view.findViewById(R.id.iconView)
        titleView = view.findViewById(R.id.titleView)
        expandArrow = view.findViewById(R.id.expandArrow)
        contentContainer = view.findViewById(R.id.contentContainer)

        // Parse custom attributes
        attrs?.let {
            val typedArray = context.obtainStyledAttributes(it, R.styleable.CollapsibleCardView)
            try {
                val title = typedArray.getString(R.styleable.CollapsibleCardView_cardTitle)
                val iconRes = typedArray.getResourceId(R.styleable.CollapsibleCardView_cardIcon, -1)
                val expanded = typedArray.getBoolean(R.styleable.CollapsibleCardView_expanded, false)

                titleView.text = title
                if (iconRes != -1) {
                    iconView.setImageResource(iconRes)
                }

                // Set initial expanded state without animation
                if (expanded) {
                    isExpanded = true
                    contentContainer.visibility = View.VISIBLE
                    expandArrow.rotation = EXPANDED_ROTATION
                }
            } finally {
                typedArray.recycle()
            }
        }

        // Set click listener on header to toggle expanded state
        headerCard.setOnClickListener {
            toggle()
        }
    }

    /**
     * Sets the title text of the card.
     *
     * @param title The title text to display
     */
    fun setTitle(title: String?) {
        titleView.text = title
    }

    /**
     * Sets the title text of the card from a string resource.
     *
     * @param titleRes The string resource ID for the title
     */
    fun setTitle(titleRes: Int) {
        titleView.setText(titleRes)
    }

    /**
     * Sets the icon of the card from a drawable resource.
     *
     * @param iconRes The drawable resource ID for the icon
     */
    fun setIcon(iconRes: Int) {
        iconView.setImageResource(iconRes)
    }

    /**
     * Sets the content view to be displayed when expanded.
     *
     * @param view The content view to display
     */
    fun setContentView(view: View) {
        contentContainer.removeAllViews()
        contentContainer.addView(view)
    }

    /**
     * Sets the content view from a layout resource.
     *
     * @param layoutRes The layout resource ID to inflate as content
     */
    fun setContentView(layoutRes: Int) {
        contentContainer.removeAllViews()
        LayoutInflater.from(context).inflate(layoutRes, contentContainer, true)
    }

    /**
     * Sets the expanded state of the card with optional animation.
     *
     * @param expanded Whether the card should be expanded
     * @param animate Whether to animate the transition
     */
    fun setExpanded(expanded: Boolean, animate: Boolean = true) {
        if (isExpanded == expanded) return

        isExpanded = expanded
        updateExpandedState(animate)
        onExpandStateChanged?.invoke(isExpanded)
    }

    /**
     * Toggles the expanded state of the card with animation.
     */
    fun toggle() {
        isExpanded = !isExpanded
        updateExpandedState(animate = true)
        onExpandStateChanged?.invoke(isExpanded)
    }

    /**
     * Returns whether the card is currently expanded.
     */
    fun isExpanded(): Boolean = isExpanded

    private fun updateExpandedState(animate: Boolean) {
        // Cancel any ongoing animation
        animator?.cancel()

        if (animate) {
            // Animate content visibility
            contentContainer.visibility = View.VISIBLE

            // Animate arrow rotation
            val startRotation = expandArrow.rotation
            val endRotation = if (isExpanded) EXPANDED_ROTATION else COLLAPSED_ROTATION

            animator = ValueAnimator.ofFloat(startRotation, endRotation).apply {
                duration = ANIMATION_DURATION
                interpolator = DecelerateInterpolator()
                addUpdateListener { animation ->
                    expandArrow.rotation = animation.animatedValue as Float
                }
                start()
            }

            if (!isExpanded) {
                // Hide content after animation would complete
                postDelayed({
                    if (!isExpanded) {
                        contentContainer.visibility = View.GONE
                    }
                }, ANIMATION_DURATION)
            }
        } else {
            // No animation, set state directly
            contentContainer.visibility = if (isExpanded) View.VISIBLE else View.GONE
            expandArrow.rotation = if (isExpanded) EXPANDED_ROTATION else COLLAPSED_ROTATION
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animator?.cancel()
    }

    companion object {
        private const val EXPANDED_ROTATION = 180f
        private const val COLLAPSED_ROTATION = 0f
        private const val ANIMATION_DURATION = 200L
    }
}
